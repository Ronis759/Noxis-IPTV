package app.iptv.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallStatsTest {
    @Test
    fun body_hasAllFieldsAndServerTime() {
        val j = InstallStats.body("2.9.86-stats", "Tanix TX5", "Android 11 (API 30)", 1000L, 2000L)
        assertTrue(j.contains("\"version\":\"2.9.86-stats\""))
        assertTrue(j.contains("\"model\":\"Tanix TX5\""))
        assertTrue(j.contains("\"android\":\"Android 11 (API 30)\""))
        assertTrue(j.contains("\"first\":1000"))
        assertTrue(j.contains("\"last\":2000"))
        assertTrue(j.contains("\".sv\":\"timestamp\""))
    }

    @Test
    fun body_escapesQuotesAndControlChars() {
        val j = InstallStats.body("1\"x\n2", "A\\B", "", 0L, 1L)
        // clean() заменяет перевод строки пробелом; кавычка и бэкслеш экранируются
        assertTrue(j.contains("\"version\":\"1\\\"x 2\""))
        assertTrue(j.contains("\"model\":\"A\\\\B\""))
    }

    @Test
    fun url_andId() {
        assertTrue(InstallStats.url("ABCDEFGHJKMNPQRS").startsWith("https://"))
        assertTrue(InstallStats.url("ABCDEFGHJKMNPQRS").contains("/installs/ABCDEFGHJKMNPQRS.json"))
    }
}
