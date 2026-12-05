package app.iptv.tv

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.Random

/**
 * Резервная копия настроек в облаке: Firebase Realtime Database по REST.
 *
 * Копия лежит по адресу `<BASE>/backups/<КОД>.json`. Код — 6 символов без похожих (0/O, 1/I/L),
 * чтобы его было легко продиктовать и ввести с пульта. На другом устройстве пользователь вводит код
 * и получает те же настройки.
 *
 * Настройки хранятся **одной строкой** в обёртке `{"data":"<base64>"}`, а не объектом: Firebase запрещает
 * символы `. # $ [ ] /` в именах ключей, а в настройках есть ключи вида `cat:<название группы>`
 * (свои группы каналов) — из-за них база отвечала 400 и копия не сохранялась. В base64 таких ключей нет.
 *
 * В облако уходит тот же текст, что и в файл ([SettingsBackup.export]), поэтому проверка и применение
 * выполняются уже существующим [SettingsBackup.parse]. Без зависимостей от Android — проверяется тестами.
 */
object CloudBackup {
    /** Адрес базы Firebase (Realtime Database). */
    const val BASE = "https://noxis-backup-default-rtdb.europe-west1.firebasedatabase.app"

    const val CODE_LEN = 6

    /** Без 0, O, 1, I, L — их легко перепутать при вводе с пульта. */
    const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

    /** Больше этого в облако не пишем и из облака не читаем. */
    const val MAX_BYTES = SettingsBackup.MAX_BYTES

    /** Имя поля обёртки. */
    const val WRAP_KEY = "data"

    private const val B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    /** Ошибка облака; [message] можно показывать пользователю. */
    class CloudError(message: String) : Exception(message)

    /** Ввод пользователя → код в верхнем регистре или null, если это не код. */
    fun normalize(raw: String?): String? {
        val s = raw?.trim()?.uppercase(Locale.ROOT) ?: return null
        if (s.length != CODE_LEN) return null
        for (c in s) if (ALPHABET.indexOf(c) < 0) return null
        return s
    }

    /** Случайный код. [rnd] передаётся в тестах для повторяемости. */
    fun newCode(rnd: Random = Random()): String {
        val sb = StringBuilder(CODE_LEN)
        repeat(CODE_LEN) { sb.append(ALPHABET[rnd.nextInt(ALPHABET.length)]) }
        return sb.toString()
    }

    /** Адрес копии с кодом [code]. */
    fun url(code: String): String = "$BASE/backups/$code.json"

    /** Тело запроса: настройки одной строкой в обёртке. */
    fun wrap(json: String): String =
        "{\"" + WRAP_KEY + "\":\"" + encode(json.toByteArray(Charsets.UTF_8)) + "\"}"

    /**
     * Тело ответа Firebase → текст настроек.
     * null — копии по коду нет. Копии старого формата (объект) возвращаются как есть.
     */
    fun unwrap(body: String?): String? {
        val b = body?.trim()
        if (b.isNullOrEmpty() || b == "null") return null
        val head = "{\"" + WRAP_KEY + "\":\""
        if (!b.startsWith(head)) return b   // старый формат: настройки лежали объектом
        val end = b.indexOf('"', head.length)   // в base64 нет ни кавычек, ни обратных слэшей
        if (end < 0) return b
        return try {
            String(decode(b.substring(head.length, end)), Charsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            throw CloudError(L.t("Копия в облаке повреждена"))
        }
    }

    /** Сохраняет настройки в облако и возвращает код для восстановления. Вызывать из фонового потока. */
    fun save(json: String): String {
        val bytes = json.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BYTES) throw CloudError(L.t("Настройки слишком большие для облака"))
        val code = newCode()
        val payload = wrap(json).toByteArray(Charsets.UTF_8)
        // print=silent — не возвращать записанные данные обратно (экономит трафик)
        val c = open(url(code) + "?print=silent", "PUT")
        try {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setFixedLengthStreamingMode(payload.size)
            c.outputStream.use { it.write(payload) }
            val rc = c.responseCode
            if (rc !in 200..299) throw CloudError(L.f("Облако отклонило сохранение (код {0})", rc) + reason(c))
        } catch (e: IOException) {
            throw CloudError(L.t("Нет связи с облаком. Проверьте интернет."))
        } finally {
            c.disconnect()
        }
        return code
    }

    /** Читает настройки по коду. Вызывать из фонового потока. */
    fun load(rawCode: String): String {
        val code = normalize(rawCode) ?: throw CloudError(L.f("Код — {0} букв и цифр", CODE_LEN))
        val c = open(url(code), "GET")
        try {
            val rc = c.responseCode
            if (rc == 404) throw CloudError(L.t("Код не найден. Проверьте, нет ли опечатки."))
            if (rc !in 200..299) throw CloudError(L.f("Облако ответило ошибкой (код {0})", rc) + reason(c))
            val text = Iptv.text(c.inputStream.use { Iptv.readLimited(it, MAX_BYTES) })
            return unwrap(text) ?: throw CloudError(L.t("Код не найден. Проверьте, нет ли опечатки."))
        } catch (e: TooBigException) {
            throw CloudError(L.t("Копия в облаке слишком большая"))
        } catch (e: IOException) {
            throw CloudError(L.t("Нет связи с облаком. Проверьте интернет."))
        } finally {
            c.disconnect()
        }
    }

    /** Текст ошибки от сервера (коротко) — чтобы в сообщении была причина, а не только код. */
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

    /** Base64 (стандартный алфавит с «=»). Свой, потому что java.util.Base64 есть только с Android 8. */
    fun encode(src: ByteArray): String {
        val sb = StringBuilder((src.size + 2) / 3 * 4)
        var i = 0
        while (i + 2 < src.size) {
            val n = ((src[i].toInt() and 0xFF) shl 16) or ((src[i + 1].toInt() and 0xFF) shl 8) or (src[i + 2].toInt() and 0xFF)
            sb.append(B64[(n ushr 18) and 0x3F])
            sb.append(B64[(n ushr 12) and 0x3F])
            sb.append(B64[(n ushr 6) and 0x3F])
            sb.append(B64[n and 0x3F])
            i += 3
        }
        when (src.size - i) {
            1 -> {
                val n = (src[i].toInt() and 0xFF) shl 16
                sb.append(B64[(n ushr 18) and 0x3F]).append(B64[(n ushr 12) and 0x3F]).append("==")
            }
            2 -> {
                val n = ((src[i].toInt() and 0xFF) shl 16) or ((src[i + 1].toInt() and 0xFF) shl 8)
                sb.append(B64[(n ushr 18) and 0x3F]).append(B64[(n ushr 12) and 0x3F])
                    .append(B64[(n ushr 6) and 0x3F]).append('=')
            }
        }
        return sb.toString()
    }

    /** Обратное к [encode]. Бросает IllegalArgumentException на испорченной строке. */
    fun decode(s: String): ByteArray {
        val clean = s.filter { !it.isWhitespace() }
        if (clean.length % 4 != 0) throw IllegalArgumentException("base64 length")
        val out = ByteArrayOutputStream(clean.length / 4 * 3)
        var i = 0
        while (i < clean.length) {
            val last = i + 4 == clean.length
            val c0 = digit(clean[i])
            val c1 = digit(clean[i + 1])
            val p2 = clean[i + 2]
            val p3 = clean[i + 3]
            if ((p2 == '=' || p3 == '=') && !last) throw IllegalArgumentException("base64 padding")
            if (p2 == '=' && p3 != '=') throw IllegalArgumentException("base64 padding")
            val c2 = if (p2 == '=') 0 else digit(p2)
            val c3 = if (p3 == '=') 0 else digit(p3)
            val n = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
            out.write((n ushr 16) and 0xFF)
            if (p2 != '=') out.write((n ushr 8) and 0xFF)
            if (p3 != '=') out.write(n and 0xFF)
            i += 4
        }
        return out.toByteArray()
    }

    private fun digit(c: Char): Int {
        val v = B64.indexOf(c)
        if (v < 0) throw IllegalArgumentException("base64 char")
        return v
    }
}
