package app.iptv.tv

import java.net.HttpURLConnection
import java.net.URL

/**
 * Анонимный учёт установок: раз в сутки приложение пишет в Firebase отдельный узел `/installs/<ID>`.
 *
 * Никаких личных данных: только сгенерированный ID (он не копируется в резервной копии настроек),
 * версия приложения, модель/версия Android и даты. IP, ссылки, плейлисты и имена не отправляются.
 *
 * Без зависимостей от Android — [body] проверяется юнит-тестами.
 */
object InstallStats {
    /** Тот же Firebase, что и у облака/привязки. */
    const val BASE = CloudBackup.BASE

    /** Как часто посылать heartbeat (мс). */
    const val INTERVAL_MS = 24L * 60 * 60 * 1000

    /** Максимальный размер ответа/тела — всё укладывается в килобайты. */
    private const val MAX_BYTES = 4096

    /** Адрес записи об установке. */
    fun url(id: String): String = "$BASE/installs/$id.json"

    /** Экранирование строки для JSON (управляющие символы не должны ломать запрос). */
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

    /** Обрезаем модель/версию до разумной длины: в Firebase нельзя писать большие значения. */
    private fun clean(s: String, max: Int): String =
        s.replace(Regex("[\\t\\n\\r]"), " ").trim().take(max)

    /**
     * Тело heartbeat. [first] и [last] — миллисекунды (серверное время Firebase ставим отдельно,
     * но для simplicity пишем локальные метки; для статистики достаточно).
     */
    fun body(version: String, model: String, android: String, first: Long, last: Long): String {
        val v = clean(version, 40)
        val m = clean(model, 80)
        val a = clean(android, 40)
        return "{\"version\":\"${jsonEsc(v)}\",\"model\":\"${jsonEsc(m)}\"," +
            "\"android\":\"${jsonEsc(a)}\",\"first\":$first,\"last\":$last," +
            "\"seen\":{\".sv\":\"timestamp\"}}"
    }

    /** Отправляет heartbeat. Вызывать из фонового потока; ошибок наружу не выпускает. */
    fun send(id: String, version: String, model: String, android: String, first: Long, last: Long): Boolean {
        if (!DeviceLink.validId(id)) return false
        val payload = body(version, model, android, first, last).toByteArray(Charsets.UTF_8)
        if (payload.size > MAX_BYTES) return false
        var conn: HttpURLConnection? = null
        try {
            conn = URL(url(id)).openConnection() as HttpURLConnection
            conn.requestMethod = "PUT"
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.setRequestProperty("User-Agent", "Noxis-IPTV")
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("Accept", "application/json")
            conn.doOutput = true
            conn.outputStream.use { it.write(payload) }
            val code = conn.responseCode
            return code in 200..299
        } catch (e: Exception) {
            return false
        } finally {
            conn?.disconnect()
        }
    }
}
