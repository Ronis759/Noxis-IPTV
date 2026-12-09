package app.iptv.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class DeviceLinkTest {
    private val testId = "AB3K9Z23456789JK"

    @Test fun generated_code_and_id_are_valid() {
        val rnd = Random(42)
        repeat(100) {
            val c = DeviceLink.newCode(rnd)
            assertEquals(CloudBackup.CODE_LEN, c.length)
            assertNotNull(DeviceLink.normalize(c))
            val id = DeviceLink.newId(rnd)
            assertEquals(DeviceLink.ID_LEN, id.length)
            assertTrue(DeviceLink.validId(id))
        }
    }

    @Test fun normalize_uppercases_and_rejects_bad_input() {
        assertEquals("AB3K9Z", DeviceLink.normalize(" ab3k9z "))
        assertNull(DeviceLink.normalize(null))
        assertNull(DeviceLink.normalize("ABC"))
        assertNull(DeviceLink.normalize("ABC0EF"))
    }

    @Test fun name_body_escapes_control_characters() {
        // Символы U+0000–U+001F (кроме убираемых cleanName) должны экранироваться,
        // иначе имя устройства испортит JSON запроса к Firebase.
        val name = "Test\u0001\b\u000C\"}{\"evil\":\"payload"
        val body = DeviceLink.nameBody(name)
        assertTrue(body.startsWith("{\"name\":\""))
        assertTrue(body.endsWith("\"}"))
        assertFalse(body.contains("\u0001"))
        assertFalse(body.contains("\b"))
        assertTrue(body.contains("\\u0001"))
        assertTrue(body.contains("\\b"))
        assertTrue(body.contains("\\f"))
        assertTrue(body.contains("\\\""))
    }

    @Test fun urls_contain_code_and_id() {
        assertTrue(DeviceLink.pairUrl("AB3K9Z").endsWith("/pair/AB3K9Z.json"))
        assertTrue(DeviceLink.deviceUrl(testId).endsWith("/devices/$testId.json"))
        assertEquals(
            "https://ronis759.github.io/Noxis-IPTV-WEB/code.html?c=AB3K9Z",
            DeviceLink.pageUrl("AB3K9Z")
        )
    }

    @Test fun payload_round_trip_keeps_names_urls_and_epg() {
        val items = listOf(
            DeviceLink.Item("Мой плейлист", "https://example.com/a.m3u", "https://example.com/epg.xml"),
            DeviceLink.Item("", "http://example.org/b.m3u8"),
            DeviceLink.Item("Кино\tи\nсериалы", "https://cdn.example.net/c.m3u", "")
        )
        val text = DeviceLink.encodePayload(items)
        val cleaned = items.map { DeviceLink.Item(DeviceLink.cleanName(it.name), it.url, DeviceLink.cleanName(it.epg)) }
        assertEquals(cleaned, DeviceLink.decodePayload(text))
    }

    @Test fun decode_accepts_line_without_epg_and_skips_broken() {
        assertEquals(
            listOf(DeviceLink.Item("", "https://example.com/a.m3u")),
            DeviceLink.decodePayload("\thttps://example.com/a.m3u\r\n")
        )
        assertEquals(
            listOf(DeviceLink.Item("Имя2", "https://example.com/b.m3u")),
            DeviceLink.decodePayload("\n\t\nИмя\t\nИмя2\thttps://example.com/b.m3u\t\r\n")
        )
    }

    @Test fun device_body_and_parse_round_trip() {
        val items = listOf(DeviceLink.Item("Плейлист", "https://example.com/a.m3u", "https://example.com/epg.xml"))
        val body = DeviceLink.deviceBody(7, "Мой ТВ", items)
        assertTrue(body.contains("\"rev\":7"))
        assertTrue(body.contains("\"updated\":{\".sv\":\"timestamp\"}"))
        val device = DeviceLink.parseDevice(body)
        assertNotNull(device)
        assertEquals(7, device!!.rev)
        assertEquals("Мой ТВ", device.name)
        assertEquals(items, device.items)
    }

    @Test fun parse_device_rejects_oversized_decoded_data() {
        // Более 64 КБ распакованных данных должно отклоняться, даже если сам JSON формально корректен.
        val huge = "x".repeat(DeviceLink.MAX_BYTES.toInt() + 1024)
        val body = "{\"rev\":1,\"updated\":2,\"name\":\"big\",\"data\":\"${CloudBackup.encode(huge.toByteArray(Charsets.UTF_8))}\"}"
        try {
            DeviceLink.parseDevice(body)
            org.junit.Assert.fail("ожидался LinkError")
        } catch (e: DeviceLink.LinkError) {
            assertEquals("Данные с сервера слишком большие", e.message)
        }
    }

    @Test fun redact_url_hides_pair_code_and_device_id() {
        val pair = DeviceLink.pairUrl("AB3K9Z")
        val device = DeviceLink.deviceUrl(testId)
        assertTrue(DeviceLink.redactUrl(pair).endsWith("/pair/[REDACTED].json"))
        assertTrue(DeviceLink.redactUrl(device).endsWith("/devices/[REDACTED].json"))
        assertFalse(DeviceLink.redactUrl(pair).contains("AB3K9Z"))
        assertFalse(DeviceLink.redactUrl(device).contains(testId))
    }

    @Test fun json_str_parses_escapes() {
        // Имя с экранированными кавычками, слешем, \n, \t и \uXXXX должно разбираться корректно.
        // Данные `data` — base64 (без спецсимволов), поэтому достаточно проверить поле name.
        val payload = "{\"rev\":3,\"updated\":123,\"name\":\"A\\\"B\\\\C\\nD\\tE\\u0416\",\"data\":\"\"}"
        val device = DeviceLink.parseDevice(payload)
        assertNotNull(device)
        assertEquals("A\"B\\C\nD\tE\u0416", device!!.name)
    }

    @Test fun parse_device_handles_missing_and_broken() {
        assertNull(DeviceLink.parseDevice(null))
        assertNull(DeviceLink.parseDevice(""))
        assertNull(DeviceLink.parseDevice("null"))
        assertNull(DeviceLink.parseDevice("{\"rev\":1}"))
    }

    @Test fun parse_pair_states() {
        assertEquals(DeviceLink.PairState.Missing, DeviceLink.parsePair(null))
        assertEquals(DeviceLink.PairState.Missing, DeviceLink.parsePair("null"))
        assertEquals(DeviceLink.PairState.Waiting, DeviceLink.parsePair("{\"ts\":1,\"state\":\"wait\"}"))
        assertEquals(DeviceLink.PairState.Ready(testId), DeviceLink.parsePair("{\"device\":\"$testId\"}"))
        assertEquals(DeviceLink.PairState.Missing, DeviceLink.parsePair("{\"device\":\"BAD\"}"))
    }

    @Test fun pair_body_has_server_time_and_tv_id() {
        val b = DeviceLink.pairBody(testId)
        assertTrue(b.contains("\"tv\":\"$testId\""))
        assertTrue(b.contains("{\".sv\":\"timestamp\"}"))
    }

    @Test fun group_key_splits_id_into_fours() {
        assertEquals("AB3K-9Z23-4567-89JK", DeviceLink.groupKey(testId))
        assertEquals("BAD", DeviceLink.groupKey("BAD"))
    }

    @Test fun valid_url_checks_scheme_and_spaces() {
        assertTrue(DeviceLink.validUrl("https://example.com/a.m3u"))
        assertTrue(DeviceLink.validUrl("  HTTP://EXAMPLE.COM/A.M3U  "))
        assertFalse(DeviceLink.validUrl("ftp://example.com/a.m3u"))
        assertFalse(DeviceLink.validUrl("https://example.com/a b.m3u"))
        assertFalse(DeviceLink.validUrl("https://"))
    }

    @Test fun clean_name_removes_control_characters() {
        assertEquals("a b c", DeviceLink.cleanName(" a\tb\nc\r "))
        assertEquals(DeviceLink.NAME_MAX, DeviceLink.cleanName("x".repeat(500)).length)
    }

    @Test fun epg_url_is_not_truncated_to_name_limit() {
        val longEpg = "https://example.com/epg/" + "a".repeat(200) + ".xml.gz"
        assertTrue(longEpg.length > DeviceLink.NAME_MAX)
        val item = DeviceLink.Item("Плейлист", "https://example.com/a.m3u", longEpg)
        val decoded = DeviceLink.decodePayload(DeviceLink.encodePayload(listOf(item))).single()
        assertEquals(longEpg, decoded.epg)
        assertEquals(DeviceLink.EPG_MAX, DeviceLink.cleanEpg("x".repeat(5000)).length)
    }
}
