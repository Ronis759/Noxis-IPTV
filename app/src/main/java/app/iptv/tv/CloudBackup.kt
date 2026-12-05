package app.iptv.tv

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

    /** Тело ответа Firebase → текст настроек; null, если копии нет (Firebase отвечает `null`). */
    fun body(text: String?): String? {
        val b = text?.trim()
        if (b.isNullOrEmpty() || b == "null") return null
        return b
    }

    /** Сохраняет настройки в облако и возвращает код для восстановления. Вызывать из фонового потока. */
    fun save(json: String): String {
        val bytes = json.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BYTES) throw CloudError(L.t("Настройки слишком большие для облака"))
        val code = newCode()
        // print=silent — не возвращать записанные данные обратно (экономит трафик)
        val c = open(url(code) + "?print=silent", "PUT")
        try {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
            val rc = c.responseCode
            if (rc !in 200..299) throw CloudError(L.f("Облако отклонило сохранение (код {0})", rc))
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
            if (rc !in 200..299) throw CloudError(L.f("Облако ответило ошибкой (код {0})", rc))
            val text = Iptv.text(c.inputStream.use { Iptv.readLimited(it, MAX_BYTES) })
            return body(text) ?: throw CloudError(L.t("Код не найден. Проверьте, нет ли опечатки."))
        } catch (e: TooBigException) {
            throw CloudError(L.t("Копия в облаке слишком большая"))
        } catch (e: IOException) {
            throw CloudError(L.t("Нет связи с облаком. Проверьте интернет."))
        } finally {
            c.disconnect()
        }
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
