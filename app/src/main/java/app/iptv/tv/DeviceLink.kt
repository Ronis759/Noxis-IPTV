package app.iptv.tv

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.Random

/**
 * Привязка телевизора к браузеру и синхронизация плейлистов через Firebase Realtime Database.
 *
 * Код (6 символов) нужен только один раз: телевизор создаёт `/pair/<КОД>` и показывает QR.
 * Браузер записывает туда device ID и удаляет ветку — дальше код больше не нужен.
 * Текущие плейлисты лежат в `/devices/<ID>` одной строкой base64 (`rev` растёт при каждой
 * отправке). Телевизор раз в 5 минут (и сразу при запуске) сверяет `rev` и забирает новое.
 *
 * Как и [CloudBackup], данные хранятся одной строкой: Firebase запрещает часть символов
 * в ключах, а `saved_playlists` содержит строки «имя\tадрес\tepg».
 *
 * Без зависимостей от Android — проверяется юнит-тестами.
 */
object DeviceLink {
    /** Ветка одноразовых кодов привязки. */
    const val PAIR_PATH = "pair"

    /** Ветка устройств. */
    const val DEVICE_PATH = "devices"

    /** Сколько живёт код привязки: 10 минут. */
    const val TTL_MS = 10L * 60 * 1000

    /** Период фоновой проверки обновлений. Сайт может меняться в любой момент — проверяем часто. */
    const val SYNC_MS = 15L * 1000

    /** Больше этого из ветки не читаем и не принимаем. */
    const val MAX_BYTES = 64L * 1024

    /** Сколько плейлистов можно передать за один раз (столько же, сколько источников). */
    const val MAX_ITEMS = Sources.MAX

    const val NAME_MAX = CloudBackup.CODE_LEN * 10
    const val URL_MAX = 2048
    const val EPG_MAX = 2048

    /** Длина ID устройства — длиннее кода, чтобы его нельзя было угадать. */
    const val ID_LEN = 16

    /** Страница сайта, где вводят код. */
    const val PAGE = "https://ronis759.github.io/Noxis-IPTV-WEB/code.html"

    /** Ошибка привязки/синхронизации; [message] можно показывать пользователю. */
    class LinkError(message: String) : Exception(message)

    /** Один плейлист: имя, ссылка, адрес программы (может быть пустым). */
    data class Item(val name: String, val url: String, val epg: String = "")

    /** Что лежит в `/pair/<КОД>`. */
    sealed class PairState {
        /** Кода нет: истёк или уже использован. */
        object Missing : PairState()

        /** Браузер ещё не привязался. */
        object Waiting : PairState()

        /** Браузер записал ID устройства. */
        data class Ready(val device: String) : PairState()
    }

    /** Прочитанное устройство. */
    data class Device(val rev: Int, val updated: Long, val items: List<Item>, val name: String = "")

    /** Ввод пользователя → код в верхнем регистре или null. */
    fun normalize(raw: String?): String? = CloudBackup.normalize(raw)

    /** Новый код привязки. [rnd] передаётся в тестах для повторяемости. */
    fun newCode(rnd: Random = Random()): String = CloudBackup.newCode(rnd)

    /** Случайный ID устройства. [rnd] передаётся в тестах для повторяемости. */
    fun newId(rnd: Random = Random()): String {
        val sb = StringBuilder(ID_LEN)
        repeat(ID_LEN) { sb.append(CloudBackup.ALPHABET[rnd.nextInt(CloudBackup.ALPHABET.length)]) }
        return sb.toString()
    }

    fun validId(raw: String?): Boolean {
        val s = raw ?: return false
        if (s.length != ID_LEN) return false
        return s.all { CloudBackup.ALPHABET.indexOf(it) >= 0 }
    }

    /** Адрес ветки кода. */
    fun pairUrl(code: String): String = "${CloudBackup.BASE}/$PAIR_PATH/$code.json"

    /** Адрес ветки устройства. */
    fun deviceUrl(id: String): String = "${CloudBackup.BASE}/$DEVICE_PATH/$id.json"

    /** Адрес страницы с уже подставленным кодом (для QR). */
    fun pageUrl(code: String): String = "$PAGE?c=$code"

    /** Строка «название\tссылка\tepg» на каждый плейлист. */
    fun encodePayload(items: List<Item>): String = items.joinToString("\n") {
        cleanName(it.name) + "\t" + it.url.trim().take(URL_MAX) + "\t" + cleanEpg(it.epg)
    }

    /** Обратное к [encodePayload]. Строки без ссылки пропускаются. */
    fun decodePayload(text: String): List<Item> =
        text.split('\n').mapNotNull { rawLine ->
            val p = rawLine.trimEnd('\r').split('\t')
            val url = p.getOrElse(1) { "" }.trim()
            if (url.isEmpty()) null else Item(cleanName(p[0]), url, cleanEpg(p.getOrElse(2) { "" }))
        }

    /** Имя без табуляций и переводов строк. */
    fun cleanName(s: String): String =
        s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim().take(NAME_MAX)

    /** Адрес программы: тот же Cleansing, но лимит больше — длинные ссылки с токенами не обрезаются до 60 символов. */
    fun cleanEpg(s: String): String =
        s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim().take(EPG_MAX)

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
        return rest.isNotEmpty() && !rest.startsWith("/")
    }

    /** Тело для `/pair/<КОД>`: серверное время и ID телевизора, к которому привязывают браузер. */
    fun pairBody(id: String): String =
        "{\"ts\":{\".sv\":\"timestamp\"},\"state\":\"wait\",\"tv\":\"$id\"}"

    /** Тело для PATCH имени устройства: не трогает rev и плейлисты. */
    fun nameBody(name: String): String = "{\"name\":\"${jsonEsc(cleanName(name))}\"}"

    /** Ключ устройства для показа человеку: «ABCD-EFGH-JKMN-PQRS». */
    fun groupKey(id: String): String =
        if (validId(id)) id.chunked(4).joinToString("-") else id

    /** Тело для `/devices/<ID>`: ревизия, серверное время, имя и данные одной строкой. */
    fun deviceBody(rev: Int, name: String, items: List<Item>): String {
        val data = CloudBackup.encode(encodePayload(items).toByteArray(Charsets.UTF_8))
        return "{\"rev\":$rev,\"updated\":{\".sv\":\"timestamp\"},\"name\":\"${jsonEsc(cleanName(name))}\",\"data\":\"$data\"}"
    }

    /** Тело ответа Firebase → устройство. null — ветки нет. */
    fun parseDevice(body: String?): Device? {
        val b = body?.trim()
        if (b.isNullOrEmpty() || b == "null") return null
        val rev = (jsonNum(b, "rev") ?: 0L).toInt()
        val updated = jsonNum(b, "updated") ?: 0L
        val name = jsonStr(b, "name") ?: ""
        val data = jsonStr(b, "data") ?: return null
        val text = try {
            val decoded = CloudBackup.decode(data)
            // Лимит JSON (MAX_BYTES) ограничивает Base64-строку, но не распакованные данные:
            // если формат изменится (например, появится сжатие), большой blob съест всю память.
            if (decoded.size > MAX_BYTES) throw LinkError(L.t("Данные с сервера слишком большие"))
            String(decoded, Charsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            throw LinkError(L.t("Плейлисты с сервера повреждены"))
        }
        return Device(rev, updated, decodePayload(text), name)
    }

    /** Тело ответа Firebase → состояние кода привязки. */
    fun parsePair(body: String?): PairState {
        val b = body?.trim()
        if (b.isNullOrEmpty() || b == "null") return PairState.Missing
        val id = jsonStr(b, "device")
        if (id.isNullOrEmpty()) return PairState.Waiting
        if (!validId(id)) return PairState.Missing
        return PairState.Ready(id)
    }

    /** Число из JSON по ключу. */
    private fun jsonNum(s: String, key: String): Long? {
        val k = "\"$key\":"
        val at = s.indexOf(k)
        if (at < 0) return null
        var i = at + k.length
        while (i < s.length && s[i] == ' ') i++
        val start = i
        while (i < s.length && (s[i].isDigit() || s[i] == '-')) i++
        return if (i == start) null else s.substring(start, i).toLongOrNull()
    }

    /**
     * Строка из JSON по ключу. Раньше бралась до первой кавычки и заменяла escape-последовательности
     * в неверном порядке: имя с `\"` или `\\` разбиралось неверно, а `\n`/`\uXXXX` не понимались вовсе.
     * bases64-поле `data` и так содержит только безопасные символы, но парсер должен быть корректным
     * для всех полей ответа.
     */
    private fun jsonStr(s: String, key: String): String? {
        val k = "\"$key\":\""
        val at = s.indexOf(k)
        if (at < 0) return null
        var i = at + k.length
        val result = StringBuilder()
        var escaped = false
        while (i < s.length) {
            val c = s[i]
            if (escaped) {
                when (c) {
                    '"' -> result.append('"')
                    '\\' -> result.append('\\')
                    '/' -> result.append('/')
                    'n' -> result.append('\n')
                    'r' -> result.append('\r')
                    't' -> result.append('\t')
                    'b' -> result.append('\b')
                    'f' -> result.append('\u000C')
                    'u' -> {
                        if (i + 4 >= s.length) return null
                        val hex = s.substring(i + 1, i + 5)
                        val code = hex.toIntOrNull(16) ?: return null
                        i += 4
                        // Суррогатная пара (эмодзи и редкие символы): старший код + младший код.
                        if (code in 0xD800..0xDBFF && i + 6 < s.length && s[i + 1] == '\\' && s[i + 2] == 'u') {
                            val low = s.substring(i + 3, i + 7).toIntOrNull(16) ?: return null
                            if (low in 0xDC00..0xDFFF) {
                                result.append(Character.toChars(0x10000 + ((code - 0xD800) shl 10) + (low - 0xDC00)))
                                i += 6
                            } else result.append(code.toChar())
                        } else result.append(code.toChar())
                    }
                    else -> return null // Некорректный escape — лучше вернуть null, чем молча испортить данные.
                }
                escaped = false
            } else {
                when (c) {
                    '"' -> return result.toString()
                    '\\' -> escaped = true
                    else -> result.append(c)
                }
            }
            i++
        }
        return null // Незакрытая строка.
    }

    /**
     * Экранирование строки для JSON. `cleanName` убирает переводы строк и табуляции, но остальные
     * управляющие символы (U+0000–U+001F) должны быть экранированы здесь: иначе они испортят JSON
     * и откроют возможность подменить поля запроса.
     */
    private fun jsonEsc(s: String): String = buildString {
        for (c in s) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                in '\u0000'..'\u001F' -> append("\\u%04x".format(c.code))
                else -> append(c)
            }
        }
    }

    /** Создаёт код привязки и сообщает браузеру ID этого телевизора. Вызывать из фонового потока. */
    fun createPair(code: String, tvId: String) {
        val c = normalize(code) ?: throw LinkError(L.f("Код — {0} букв и цифр", CloudBackup.CODE_LEN))
        if (!validId(tvId)) throw LinkError(L.t("Некорректный ID устройства"))
        request(pairUrl(c), "PUT", pairBody(tvId).toByteArray(Charsets.UTF_8))
    }

    /** Браузер привязался: возвращает ID устройства или null, если ещё ждём. */
    fun readPair(code: String): PairState {
        val c = normalize(code) ?: throw LinkError(L.f("Код — {0} букв и цифр", CloudBackup.CODE_LEN))
        val body = try {
            request(pairUrl(c), "GET", null)
        } catch (e: Missing) {
            return PairState.Missing
        }
        return parsePair(body)
    }

    /** Удаляет код (привязка состоялась или окно закрыли). Ошибки не важны. */
    fun removePair(code: String) {
        val c = normalize(code) ?: return
        try { request(pairUrl(c), "DELETE", null) } catch (e: Exception) {}
    }

    /** Публикует текущие плейлисты устройства. Вызывать из фонового потока. */
    fun saveDevice(id: String, rev: Int, name: String, items: List<Item>) {
        if (!validId(id)) throw LinkError(L.t("Некорректный ID устройства"))
        val body = deviceBody(rev, name, items).toByteArray(Charsets.UTF_8)
        request(deviceUrl(id), "PUT", body)
    }

    /** Обновляет только имя устройства — без изменения rev и списка плейлистов. */
    fun saveName(id: String, name: String) {
        if (!validId(id)) return
        try { request(deviceUrl(id), "PATCH", nameBody(name).toByteArray(Charsets.UTF_8)) } catch (e: Exception) {}
    }

    /** Читает устройство. Вызывать из фонового потока. */
    fun readDevice(id: String): Device? {
        if (!validId(id)) throw LinkError(L.t("Некорректный ID устройства"))
        val body = try {
            request(deviceUrl(id), "GET", null)
        } catch (e: Missing) {
            return null
        }
        return try { parseDevice(body) } catch (e: LinkError) { null }
    }

    /** Удаляет устройство с сервера. Ошибки не важны. */
    fun removeDevice(id: String) {
        if (!validId(id)) return
        try { request(deviceUrl(id), "DELETE", null) } catch (e: Exception) {}
    }

    /** Ответ сервера или исключение Missing при 404. */
    private class Missing : Exception()

    /**
     * Маскирует код привязки и ID устройства в URL: они не должны попадать в сообщения об ошибках
     * и логи (например, при сетевом сбое в стеке исключения виден полный адрес запроса).
     */
    internal fun redactUrl(url: String): String =
        url.replace(Regex("/(pair|devices)/[A-Z0-9]{6,16}"), "/$1/[REDACTED]")

    private fun request(u: String, method: String, body: ByteArray?): String {
        val url = if (body == null) u else "$u?print=silent"
        val c = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: Exception) {
            // Исключение от java.net.URL может содержать весь адрес с кодом/ID — не пропускаем его наружу.
            throw LinkError(L.t("Нет связи с облаком. Проверьте интернет. (") + redactUrl(url) + ")")
        }
        c.requestMethod = method
        c.connectTimeout = 15000
        c.readTimeout = 40000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "Noxis-IPTV")
        c.setRequestProperty("Accept", "application/json")
        try {
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
            }
            val rc = c.responseCode
            if (rc == 404) throw Missing()
            if (rc !in 200..299) throw LinkError(L.f("Облако ответило ошибкой (код {0})", rc) + " (" + redactUrl(url) + ")" + reason(c))
            if (method == "GET") return Iptv.text(c.inputStream.use { Iptv.readLimited(it, MAX_BYTES) })
            return ""
        } catch (e: TooBigException) {
            throw LinkError(L.t("Данные с сервера слишком большие"))
        } catch (e: IOException) {
            throw LinkError(L.t("Нет связи с облаком. Проверьте интернет. (") + redactUrl(url) + ")")
        } finally {
            c.disconnect()
        }
    }

    private fun reason(c: HttpURLConnection): String {
        val t = try {
            val b = c.errorStream?.use { Iptv.readLimited(it, 512) }
            if (b == null) "" else Iptv.text(b).replace('\n', ' ').trim()
        } catch (e: Exception) { "" }
        if (t.isEmpty()) return ""
        val short = if (t.length > 200) t.substring(0, 200) + "…" else t
        return ": " + short
    }
}
