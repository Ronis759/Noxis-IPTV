package app.iptv.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class TransferCodeTest {
    @Test fun generated_code_is_valid() {
        val rnd = Random(42)
        repeat(100) {
            val c = TransferCode.newCode(rnd)
            assertEquals(CloudBackup.CODE_LEN, c.length)
            assertNotNull(TransferCode.normalize(c))
        }
    }

    @Test fun normalize_uppercases_and_rejects_bad_input() {
        assertEquals("AB3K9Z", TransferCode.normalize(" ab3k9z "))
        assertNull(TransferCode.normalize(null))
        assertNull(TransferCode.normalize("ABC"))
        assertNull(TransferCode.normalize("ABC0EF"))
    }

    @Test fun url_and_page_url_contain_code() {
        val u = TransferCode.url("AB3K9Z")
        assertTrue(u.startsWith(CloudBackup.BASE))
        assertTrue(u.endsWith("/transfer/AB3K9Z.json"))
        assertEquals(
            "https://ronis759.github.io/Noxis-IPTV-WEB/code.html?c=AB3K9Z",
            TransferCode.pageUrl("AB3K9Z")
        )
    }

    @Test fun payload_round_trip_keeps_names_and_urls() {
        val items = listOf(
            TransferCode.Item("Мой плейлист", "https://example.com/a.m3u"),
            TransferCode.Item("", "http://example.org/b.m3u8"),
            TransferCode.Item("Кино\tи\nсериалы", "https://cdn.example.net/c.m3u")
        )
        val text = TransferCode.encodePayload(items)
        // имена очищаются от табуляций и переводов строк при кодировании
        val cleaned = items.map { TransferCode.Item(TransferCode.cleanName(it.name), it.url) }
        assertEquals(cleaned, TransferCode.decodePayload(text))
    }

    @Test fun decode_accepts_line_without_name() {
        val got = TransferCode.decodePayload("https://example.com/a.m3u")
        assertEquals(listOf(TransferCode.Item("", "https://example.com/a.m3u")), got)
    }

    @Test fun decode_accepts_leading_tab_for_empty_name() {
        val got = TransferCode.decodePayload("\thttps://example.com/a.m3u")
        assertEquals(listOf(TransferCode.Item("", "https://example.com/a.m3u")), got)
    }

    @Test fun decode_skips_empty_and_broken_lines() {
        val got = TransferCode.decodePayload("\n\t\nИмя\t\nИмя2\thttps://example.com/a.m3u\r\n")
        assertEquals(listOf(TransferCode.Item("Имя2", "https://example.com/a.m3u")), got)
    }

    @Test fun wrap_and_unwrap_pass_data_through_firebase_shape() {
        val items = listOf(TransferCode.Item("Плейлист", "https://example.com/a.m3u"))
        val wrapped = TransferCode.wrap(items)
        assertTrue(wrapped.startsWith("{\"data\":\""))
        assertTrue(wrapped.endsWith("\"}"))
        val data = TransferCode.unwrap(wrapped)
        assertNotNull(data)
        assertEquals(items, TransferCode.decodePayload(String(CloudBackup.decode(data!!), Charsets.UTF_8)))
    }

    @Test fun unwrap_returns_null_while_waiting() {
        assertNull(TransferCode.unwrap(null))
        assertNull(TransferCode.unwrap(""))
        assertNull(TransferCode.unwrap("null"))
        assertNull(TransferCode.unwrap("{\"ts\":1,\"state\":\"wait\"}"))
    }

    @Test fun unwrap_finds_data_in_any_key_order() {
        val wrapped = TransferCode.wrap(listOf(TransferCode.Item("", "https://example.com/a.m3u")))
        val inner = wrapped.removePrefix("{\"data\":\"").removeSuffix("\"}")
        val reordered = "{\"ts\":1,\"data\":\"$inner\"}"
        assertEquals(inner, TransferCode.unwrap(reordered))
    }

    @Test fun valid_url_checks_scheme_and_spaces() {
        assertTrue(TransferCode.validUrl("https://example.com/a.m3u"))
        assertTrue(TransferCode.validUrl("http://example.com/a.m3u"))
        assertTrue(TransferCode.validUrl("  HTTPS://EXAMPLE.COM/A.M3U  "))
        assertFalse(TransferCode.validUrl("ftp://example.com/a.m3u"))
        assertFalse(TransferCode.validUrl("example.com/a.m3u"))
        assertFalse(TransferCode.validUrl("https://example.com/a b.m3u"))
        assertFalse(TransferCode.validUrl("https://"))
        assertFalse(TransferCode.validUrl(""))
    }

    @Test fun prepare_drops_duplicates_invalid_and_limits() {
        val existing = listOf("https://example.com/old.m3u")
        val items = listOf(
            TransferCode.Item("Старый", "https://example.com/old.m3u"),
            TransferCode.Item("Плохой", "ftp://example.com/bad.m3u"),
            TransferCode.Item("Новый", "https://example.com/new.m3u"),
            TransferCode.Item("Новый2", "https://example.com/new.m3u")
        )
        assertEquals(
            listOf(TransferCode.Item("Новый", "https://example.com/new.m3u")),
            TransferCode.prepare(items, existing)
        )
        val many = (1..20).map { TransferCode.Item("p$it", "https://example.com/$it.m3u") }
        assertEquals(3, TransferCode.prepare(many, emptyList(), max = 3).size)
    }

    @Test fun clean_name_removes_control_characters() {
        assertEquals("a b c", TransferCode.cleanName(" a\tb\nc\r "))
        assertEquals(TransferCode.NAME_MAX, TransferCode.cleanName("x".repeat(500)).length)
    }
}
