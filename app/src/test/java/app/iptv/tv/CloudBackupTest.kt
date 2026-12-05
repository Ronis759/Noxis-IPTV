package app.iptv.tv

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64
import java.util.Random

class CloudBackupTest {
    @Test fun code_has_expected_length_and_alphabet() {
        val rnd = Random(42)
        repeat(200) {
            val c = CloudBackup.newCode(rnd)
            assertEquals(CloudBackup.CODE_LEN, c.length)
            for (ch in c) assertTrue("символ $ch вне алфавита", ch in CloudBackup.ALPHABET)
        }
    }

    @Test fun generated_code_is_accepted_by_normalize() {
        val rnd = Random(7)
        repeat(100) { assertNotNull(CloudBackup.normalize(CloudBackup.newCode(rnd))) }
    }

    @Test fun normalize_uppercases_and_trims() {
        assertEquals("AB3K9Z", CloudBackup.normalize("ab3k9z"))
        assertEquals("AB3K9Z", CloudBackup.normalize("  Ab3K9z \n"))
    }

    @Test fun normalize_rejects_wrong_input() {
        assertNull(CloudBackup.normalize(null))
        assertNull(CloudBackup.normalize(""))
        assertNull(CloudBackup.normalize("ABC"))                 // короткий
        assertNull(CloudBackup.normalize("ABCDEFG"))             // длинный
        assertNull(CloudBackup.normalize("ABC0EF"))              // 0 не используется
        assertNull(CloudBackup.normalize("ABCOEF"))              // O не используется
        assertNull(CloudBackup.normalize("ABC1EF"))              // 1 не используется
        assertNull(CloudBackup.normalize("ABCIEF"))              // I не используется
        assertNull(CloudBackup.normalize("ABCLEF"))              // L не используется
        assertNull(CloudBackup.normalize("AB-EFG"))
    }

    @Test fun url_points_to_the_code() {
        val u = CloudBackup.url("AB3K9Z")
        assertTrue(u.startsWith(CloudBackup.BASE))
        assertTrue(u.endsWith("/backups/AB3K9Z.json"))
    }

    @Test fun body_means_no_copy_for_null_and_empty() {
        assertNull(CloudBackup.unwrap(null))
        assertNull(CloudBackup.unwrap(""))
        assertNull(CloudBackup.unwrap("   "))
        assertNull(CloudBackup.unwrap("null"))
        assertNull(CloudBackup.unwrap(" null \n"))
    }

    @Test fun base64_matches_java_implementation() {
        val rnd = Random(123)
        for (len in 0..40) {
            val b = ByteArray(len)
            rnd.nextBytes(b)
            assertEquals(Base64.getEncoder().encodeToString(b), CloudBackup.encode(b))
            assertArrayEquals(b, CloudBackup.decode(CloudBackup.encode(b)))
        }
        val text = "Сервер «1» #2 . / \\ \"кавычки\"\nвторая строка"
        val bytes = text.toByteArray(Charsets.UTF_8)
        assertEquals(Base64.getEncoder().encodeToString(bytes), CloudBackup.encode(bytes))
        assertEquals(text, String(CloudBackup.decode(CloudBackup.encode(bytes)), Charsets.UTF_8))
    }

    @Test fun decode_rejects_broken_base64() {
        for (bad in listOf("abc", "ab=c", "a===", "ab$=", "!!!!")) {
            try {
                CloudBackup.decode(bad)
                fail("должно быть исключение для $bad")
            } catch (e: IllegalArgumentException) { /* ожидаемо */ }
        }
    }

    @Test fun wrap_and_unwrap_keep_settings_untouched() {
        // именно эти символы Firebase не принимает в ключах: # . / — теперь они внутри строки
        val json = "{\n  \"format\": \"noxis-iptv-settings\",\n  \"settings\": {\n" +
            "    \"cat:Кино HD #2\": [\"a\"],\n    \"cat:Спорт.HD\": [\"b\"],\n    \"cat:18+/xx\": [\"c\"],\n" +
            "    \"srvn\": \"Сервер \\\"1\\\"\",\n    \"order\": \"A\\nБ\\nC\"\n  }\n}\n"
        val wrapped = CloudBackup.wrap(json)
        assertTrue(wrapped.startsWith("{\"data\":\""))
        assertTrue(wrapped.endsWith("\"}"))
        assertTrue(wrapped.indexOf('#') < 0 && wrapped.indexOf('.') < 0)   // символов, запрещённых Firebase, нет
        assertEquals(json, CloudBackup.unwrap(wrapped))
    }

    @Test fun unwrap_reads_old_object_copies() {
        val old = "{\"format\":\"noxis-iptv-settings\",\"settings\":{\"pl\":\"local\"}}"
        assertEquals(old, CloudBackup.unwrap(old))
    }

    @Test fun unwrap_survives_whitespace_around_wrapper() {
        val json = "{\"format\":\"x\"}"
        val wrapped = "  " + CloudBackup.wrap(json) + " \n"
        assertEquals(json, CloudBackup.unwrap(wrapped))
    }
}
