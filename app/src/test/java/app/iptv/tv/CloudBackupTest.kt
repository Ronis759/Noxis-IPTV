package app.iptv.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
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
        assertNull(CloudBackup.body(null))
        assertNull(CloudBackup.body(""))
        assertNull(CloudBackup.body("   "))
        assertNull(CloudBackup.body("null"))
        assertNull(CloudBackup.body(" null \n"))
    }

    @Test fun body_returns_settings_text() {
        val json = "{\n  \"format\": \"noxis-iptv-settings\",\n  \"settings\": {}\n}"
        assertEquals(json, CloudBackup.body("  $json \n"))
    }
}
