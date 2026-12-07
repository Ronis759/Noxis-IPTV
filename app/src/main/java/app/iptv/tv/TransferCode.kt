package app.iptv.tv

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.Random

/**
 * Передача плейлистов с телефона на телевизор по короткому коду (как в ELARA IPTV Player).
 *
 * Телевизор создаёт во временной ветке Firebase `<BASE>/transfer/<КОД>.json` пустую «коробочку»
 * `{"ts":<серверное время>,"state":"wait"}` и показывает код. На телефоне страница сайта записывает туда же
 * `{"data":"<base64>"}`, где внутри строки «название\tссылка». Телевизор раз в пару секунд читает
 * ветку, добавляет плейлисты и удаляет её.
 *
 * Base64 — по той же причине, что и в [CloudBackup]: Firebase запрещает часть символов в ключах,
 * а одной строкой проще передавать данные и проверять размер.
 *
 * Без зависимостей от Android — проверяется юнит-тестами.
 */
object TransferCode {
    /** Ветка Firebase для временных передач. */
    const val PATH = "transfer"

    /** Сколько живёт код: 10 минут. */
    const val TTL_MS = 10L * 60 * 1000

    /** Больше этого из ветки не читаем и не принимаем. */
    const val MAX_BYTES = 64L * 1024

    /** Сколько плейлистов можно передать за один раз (столько же, сколько источников). */
    const val MAX_ITEMS = Sources.MAX

    const val NAME_MAX = 100
    const val URL_MAX = 2048

    /** Страница сайта, где вводят код. */
    const val PAGE = "https://ronis759.github.io/Noxis-IPTV-WEB/code.html"

    /** Ошибка передачи; [message] можно показывать пользователю. */
    class TransferError(message: String) : Exception(message)

    /** Один плейлист, присланный с телефона. */
    data class Item(val name: String, val url: String)

    /** Что лежит во временной ветке. */
    sealed class State {
        /** Ветки нет: код истёк или его удалили. */
        object Missing : State()

        /** Ветка есть, но телефон ещё ничего не прислал. */
        object Waiting : State()

        /** Телефон прислал плейлисты. */
        data class Ready(val items: List<Item>) : State()
    }

    /** Ввод пользователя → код в верхнем регистре или null. */
    fun normalize(raw: String?): String? = CloudBackup.normalize(raw)

    /** Новый код. [rnd] передаётся в тестах для повторяемости. */
    fun newCode(rnd: Random = Random()): String = CloudBackup.newCode(rnd)

    /** Адрес ветки с кодом [code]. */
    fun url(code: String): String = "${CloudBackup.BASE}/$PATH/$code.json"

    /** Адрес страницы с уже подставленным кодом (для QR). */
    fun pageUrl(code: String): String = "$PAGE?c=$code"

    /** Строка «название\tссылка» на каждый плейлист. */
    fun encodePayload(items: List<Item>): String =
        items.joinToString("\n") { cleanName(it.name) + "\t" + it.url.trim() }

    /** Обратное к [encodePayload]. Строки без ссылки пропускаются. */
    fun decodePayload(text: String): List<Item> =
        text.split('\n').mapNotNull { rawLine ->
            val line = rawLine.trimEnd('\r')
            if (line.isBlank()) return@mapNotNull null
            val tab = line.indexOf('\t')
            val name = if (tab < 0) "" else cleanName(line.substring(0, tab))
            val url = (if (tab < 0) line else line.substring(tab + 1)).trim()
            if (url.isEmpty()) null else Item(name, url)
        }

    /** Тело запроса с плейлистами — для тестов и единообразия с [CloudBackup.wrap]. */
    fun wrap(items: List<Item>): String =
        "{\"data\":\"" + CloudBackup.encode(encodePayload(items).toByteArray(Charsets.UTF_8)) + "\"}"

    /**
     * Тело ответа Firebase → данные телефона.
     * null — телефон ещё не прислал плейлисты (ветка в состоянии ожидания).
     */
    fun unwrap(body: String?): String? {
        val b = body?.trim()
        if (b.isNullOrEmpty() || b == "null") return null
        val key = "\"data\":\""
        val at = b.indexOf(key)
        if (at < 0) return null
        val start = at + key.length
        val end = b.indexOf('"', start)   // в base64 нет кавычек и обратных слэшей
        if (end < 0) return null
        return b.substring(start, end)
    }

    /** Имя без табуляций и переводов строк, не длиннее [NAME_MAX]. */
    fun cleanName(s: String): String =
        s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim().take(NAME_MAX)

    /** Ссылка на плейлист: http/https, без пробелов и в разумных пределах. */
    fun validUrl(raw: String): Boolean {
        val s = raw.trim()
        if (s.length < 8 || s.length > URL_MAX) return false
        if (s.any { it.isWhitespace() }) return false
        val lower = s.lowercase(Locale.ROOT)
        val rest = when {
            lower.startsWith("https://") -> s.substring(8)
            lower.startsWith("http://") -> s.substring(7)
            else -> return false
        }
        // после схемы должен быть адрес, а не пустая строка или сразу слэш
        return rest.isNotEmpty() && !rest.startsWith("/")
    }

    /**
     * Оставляет только новые и правильные плейлисты: без повторов с [existing], без плохих ссылок,
     * не больше [max] штук. Порядок сохраняется.
     */
    fun prepare(items: List<Item>, existing: List<String>, max: Int = MAX_ITEMS): List<Item> {
        val seen = HashSet(existing)
        val out = ArrayList<Item>()
        for (it in items) {
            val url = it.url.trim()
            if (!validUrl(url)) continue
            if (!seen.add(url)) continue
            if (out.size >= max) break
            out.add(Item(cleanName(it.name), url))
        }
        return out
    }

    /** Создаёт временную ветку. Вызывать из фонового потока. */
    fun create(code: String) {
        val c = normalize(code) ?: throw TransferError(L.f("Код — {0} букв и цифр", CloudBackup.CODE_LEN))
        // Время создания ставит сам Firebase: {".sv":"timestamp"} заменяется серверным временем.
        // Часы у ТВ-боксов часто отстают, а страница на телефоне сверяет срок по своим часам —
        // с локальным временем код выглядел бы «истёкшим» сразу после создания.
        val body = "{\"ts\":{\".sv\":\"timestamp\"},\"state\":\"wait\"}".toByteArray(Charsets.UTF_8)
        // print=silent — не возвращать записанные данные обратно (экономит трафик)
        val conn = open(url(c) + "?print=silent", "PUT")
        try {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }
            val rc = conn.responseCode
            if (rc !in 200..299) throw TransferError(L.f("Облако отклонило код (код {0})", rc) + reason(conn))
        } catch (e: IOException) {
            throw TransferError(L.t("Нет связи с облаком. Проверьте интернет."))
        } finally {
            conn.disconnect()
        }
    }

    /** Читает ветку. Вызывать из фонового потока. */
    fun fetch(rawCode: String): State {
        val code = normalize(rawCode) ?: throw TransferError(L.f("Код — {0} букв и цифр", CloudBackup.CODE_LEN))
        val conn = open(url(code), "GET")
        try {
            val rc = conn.responseCode
            if (rc == 404) return State.Missing
            if (rc !in 200..299) throw TransferError(L.f("Облако ответило ошибкой (код {0})", rc) + reason(conn))
            val body = Iptv.text(conn.inputStream.use { Iptv.readLimited(it, MAX_BYTES) })
            if (body.trim().isEmpty() || body.trim() == "null") return State.Missing
            val data = unwrap(body) ?: return State.Waiting
            val text = try {
                String(CloudBackup.decode(data), Charsets.UTF_8)
            } catch (e: IllegalArgumentException) {
                throw TransferError(L.t("Данные с телефона повреждены"))
            }
            val items = decodePayload(text)
            return if (items.isEmpty()) State.Waiting else State.Ready(items)
        } catch (e: TooBigException) {
            throw TransferError(L.t("Данные с телефона слишком большие"))
        } catch (e: IOException) {
            throw TransferError(L.t("Нет связи с облаком. Проверьте интернет."))
        } finally {
            conn.disconnect()
        }
    }

    /** Удаляет временную ветку. Ошибки не важны: она всё равно скоро станет ненужной. */
    fun remove(code: String) {
        val c = normalize(code) ?: return
        try {
            val conn = open(url(c), "DELETE")
            try { conn.responseCode } finally { conn.disconnect() }
        } catch (e: Exception) {
            // сеть недоступна — ветка останется, но прочитать её уже никто не сможет без кода
        }
    }

    /** Короткий текст ошибки от сервера. */
    private fun reason(c: HttpURLConnection): String {
        val t = try {
            val b = c.errorStream?.use { Iptv.readLimited(it, 512) }
            if (b == null) "" else Iptv.text(b).replace('\n', ' ').trim()
        } catch (e: Exception) { "" }
        if (t.isEmpty()) return ""
        val short = if (t.length > 200) t.substring(0, 200) + "…" else t
        return ": " + short
    }

    private fun open(u: String, method: String): HttpURLConnection {
        val c = URL(u).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 15000
        c.readTimeout = 40000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "Noxis-IPTV")
        c.setRequestProperty("Accept", "application/json")
        return c
    }
}
