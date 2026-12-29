package app.iptv.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import java.util.zip.GZIPOutputStream

class IptvTest {
    /** Скопировано меньше, чем заявил сервер, — это обрыв, а не полный файл. */
    @Test fun short_copy_is_detected() {
        val out = ByteArrayOutputStream()
        val got = Iptv.copyLimited(ByteArrayInputStream("12345".toByteArray()), out, 100)
        assertEquals(5L, got)   // вызывающий сравнивает с Content-Length и сам решает, что ответ неполный
        assertEquals("12345", out.toString("UTF-8"))
    }

    /** Ответ больше лимита обрывается исключением, файл не получает лишних данных. */
    @Test fun copy_limit_is_enforced() {
        try {
            Iptv.copyLimited(ByteArrayInputStream(ByteArray(1000)), ByteArrayOutputStream(), 10)
            fail("лимит не проверен")
        } catch (e: TooBigException) { }
    }


    private fun ch(url: String, ctype: String = "", csrc: String = "", name: String = "Канал") =
        Channel(0, "", name, "", "", "Группа", url, 0, ctype, csrc)

    private val s = 1700000000L
    private val e = 1700003600L

    // ---------- M3U ----------

    @Test fun m3u_attributes_name_group_header() {
        val t = """#EXTM3U url-tvg="http://epg.example/x.xml.gz, http://other" catchup="shift"
#EXTINF:-1 tvg-id="a1" tvg-name="Первый HD" tvg-logo="http://l/a.png" group-title="Новости" catchup-days="3",Первый, канал
http://h/a
#EXTINF:-1,Без атрибутов
#EXTGRP:Кино
http://h/b
"""
        val p = Iptv.parseM3u(t)
        assertEquals("http://epg.example/x.xml.gz", p.epgUrl)
        assertEquals(2, p.ch.size)
        val a = p.ch[0]
        assertEquals("a1", a.id)
        assertEquals("Первый, канал", a.name)      // запятая в названии не обрезает его
        assertEquals("Первый HD", a.tname)
        assertEquals("http://l/a.png", a.logo)
        assertEquals("Новости", a.group)
        assertEquals(3, a.days)
        assertEquals("shift", a.ctype)             // тип архива берётся из заголовка
        assertEquals("http://h/a", a.url)
        val b = p.ch[1]
        assertEquals("Без атрибутов", b.name)
        assertEquals("Кино", b.group)              // #EXTGRP после #EXTINF
        assertEquals(1, b.idx)
    }

    @Test fun m3u_header_epg_variants() {
        // без кавычек (как у плейлистов shara.tv)
        assertEquals("https://st-eu.shara.tv/epg/epg.xml.gz",
            Iptv.parseM3u("#EXTM3U url-tvg=https://st-eu.shara.tv/epg/epg.xml.gz\n#EXTINF:-1,A\nhttp://h/a\n").epgUrl)
        // одинарные кавычки
        assertEquals("https://st-eu.shara.tv/epg/epg.xml.gz",
            Iptv.parseM3u("#EXTM3U url-tvg='https://st-eu.shara.tv/epg/epg.xml.gz'\n#EXTINF:-1,A\nhttp://h/a\n").epgUrl)
        // альтернативные имена атрибута
        assertEquals("http://epg/x.xml.gz",
            Iptv.parseM3u("#EXTM3U x-tvg-url=\"http://epg/x.xml.gz\"\n#EXTINF:-1,A\nhttp://h/a\n").epgUrl)
        assertEquals("http://epg/y.xml.gz",
            Iptv.parseM3u("#EXTM3U tvg-url=\"http://epg/y.xml.gz\"\n#EXTINF:-1,A\nhttp://h/a\n").epgUrl)
        // без url-tvg — пусто (будет общий адрес)
        assertEquals("", Iptv.parseM3u("#EXTM3U\n#EXTINF:-1,A\nhttp://h/a\n").epgUrl)
    }

    @Test fun m3u_comma_inside_quoted_attribute() {
        val p = Iptv.parseM3u("#EXTM3U\n#EXTINF:-1 tvg-name=\"A, B\",Имя\nhttp://h/x\n")
        assertEquals("Имя", p.ch[0].name)
        assertEquals("A, B", p.ch[0].tname)
        assertEquals("Без группы", p.ch[0].group)
    }

    @Test fun m3u_duplicate_names_get_unique_order_keys() {
        val p = Iptv.parseM3u("#EXTM3U\n#EXTINF:-1,Кино\nhttp://h/1\n#EXTINF:-1,Кино\nhttp://h/2\n")
        assertEquals("Кино", p.ch[0].okey)
        assertEquals("Кино#2", p.ch[1].okey)
    }

    @Test fun m3u_url_without_extinf_is_ignored() {
        assertEquals(0, Iptv.parseM3u("#EXTM3U\nhttp://h/orphan\n").ch.size)
    }

    // ---------- servers.txt ----------

    @Test fun servers_file() {
        val t = """# комментарий
Домашний | https://example.com/p.m3u | https://example.com/e.xml.gz
Дача | https://example.org/p.m3u
https://solo.example.net/list.m3u
ftp://bad | x
// ещё комментарий
"""
        val l = Iptv.parseServers(t)
        assertEquals(3, l.size)
        assertEquals("Домашний", l[0].name)
        assertEquals("https://example.com/e.xml.gz", l[0].epg)
        assertEquals("", l[1].epg)
        assertEquals("solo.example.net", l[2].name)   // без названия — имя хоста
    }

    // ---------- ссылки на архив ----------

    @Test fun archive_flussonic_hls_and_mpegts() {
        assertEquals(
            "http://h/live/a/index-1700000000-3600.m3u8?token=1",
            Iptv.arcUrl(ch("http://h/live/a/index.m3u8?token=1", "flussonic"), s, e, "flussonic")
        )
        assertEquals(
            "http://h/live/a/timeshift_abs-1700000000.ts?token=1",
            Iptv.arcUrl(ch("http://h/live/a/mpegts?token=1", "flussonic"), s, e, "flussonic")
        )
    }

    @Test fun archive_catchup_source_template() {
        assertEquals(
            "http://h/a?s=1700000000&d=3600",
            Iptv.arcUrl(ch("http://h/a", csrc = "?s={start}&d={duration}"), s, e, "flussonic")
        )
    }

    @Test fun archive_append_and_shift_fallback() {
        assertTrue(Iptv.arcUrl(ch("http://h/a", "append"), s, e, "x").startsWith("http://h/a?utc=1700000000&lutc="))
        assertTrue(Iptv.arcUrl(ch("http://h/a?k=1"), s, e, "shift").startsWith("http://h/a?k=1&utc=1700000000&lutc="))
    }

    @Test fun archive_candidates_are_deduplicated() {
        val l = Iptv.arcCandidates(ch("http://h/live/a/index.m3u8", "flussonic"), s, e, "flussonic")
        // HLS-варианты (index, video) идут раньше ?utc&lutc; index-… совпал с первым и убран
        assertEquals(listOf(0, 2, 1), l.map { it.first })
        assertEquals(l.size, l.map { it.second }.distinct().size)
    }

    @Test fun archive_candidates_prefer_resolved_host_for_hls() {
        val c = ch("http://balancer/live/a/video.m3u8?token=1", "flussonic")
        val l = Iptv.arcCandidates(c, s, e, "flussonic", "http://cdn/live/a/video.m3u8?token=2")
        assertEquals(listOf(10, 12, 0, 2, 1, 11), l.map { it.first })
        assertEquals("http://cdn/live/a/index-$s-3600.m3u8?token=2", l[0].second)
        assertEquals("http://cdn/live/a/video-$s-3600.m3u8?token=2", l[1].second)
        // неперематываемый .ts — в самом конце
        assertTrue(l.last().second.endsWith("timeshift_abs-$s.ts?token=2"))
    }

    @Test fun archive_end_guards_unfinished_tail() {
        // прошедшая передача не обрезается
        assertEquals(5000L, Iptv.archiveEnd(1000, 5000, 6000))
        // идущая: конец окна — на 15 с раньше «сейчас»
        assertEquals(2985L, Iptv.archiveEnd(1000, 5000, 3000))
        // передача только началась: окно всё равно не пустое
        assertEquals(1010L, Iptv.archiveEnd(1000, 5000, 1010))
        assertEquals(1005L, Iptv.archiveEnd(1000, 5000, 1005))
    }

    @Test fun archive_candidates_for_running_program_end_before_now() {
        val now = System.currentTimeMillis() / 1000
        val st = now - 600
        val en = now + 600
        val c = ch("http://h/live/tok/rentvHD/video.m3u8", "flussonic")
        val l = Iptv.arcCandidates(c, st, en, "flussonic")
        val m = Regex("""index-(\d+)-(\d+)\.m3u8$""").find(l[0].second)!!
        assertEquals(st.toString(), m.groupValues[1])
        val dur = m.groupValues[2].toLong()
        assertTrue("длительность окна $dur", dur in (600 - 17)..(600 - 13))
        // ?utc&lutc тоже ограничен записанным окном, а не будущим концом передачи
        assertTrue(l.first { it.first == 1 }.second.contains("lutc=${st + dur}"))
    }

    @Test fun diag_url_keeps_only_last_folder_and_file() {
        assertEquals(
            "https://pr.gazoni1.com/…/rentvHD/video.m3u8",
            Iptv.diagUrl("https://pr.gazoni1.com/live/s.269805.secret/rentvHD/video.m3u8?token=1")
        )
        assertEquals("http://h/…/index.m3u8", Iptv.diagUrl("http://h/index.m3u8"))
        assertEquals("http://h/…/a/b.m3u8", Iptv.diagUrl("http://u:p@h/a/b.m3u8"))
    }

    // ---------- кодировка и размер ----------

    @Test fun decode_utf8_and_cp1251() {
        assertEquals("Привет", Iptv.decode("Привет".toByteArray(Charsets.UTF_8)))
        assertEquals("Привет", Iptv.decode("Привет".toByteArray(Charset.forName("windows-1251"))))
    }

    @Test fun text_strips_bom_and_unpacks_gzip() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "abc".toByteArray()
        assertEquals("abc", Iptv.text(bom))
        val bo = ByteArrayOutputStream()
        GZIPOutputStream(bo).use { it.write("Привет".toByteArray(Charsets.UTF_8)) }
        assertEquals("Привет", Iptv.text(bo.toByteArray()))
    }

    @Test fun readLimited_enforces_limit() {
        assertEquals(100, Iptv.readLimited(ByteArrayInputStream(ByteArray(100)), 100).size)
        try {
            Iptv.readLimited(ByteArrayInputStream(ByteArray(101)), 100)
            fail("ожидалось TooBigException")
        } catch (x: TooBigException) { /* ok */ }
    }

    // ---------- скрытие ссылок в ошибках ----------

    @Test fun redact_url_drops_credentials_path_and_query() {
        assertEquals("http://host.tld:8080", Iptv.redactUrl("http://user:pass@host.tld:8080/path?x=1"))
        assertEquals("udp://239.1.1.1:1234", Iptv.redactUrl("udp://@239.1.1.1:1234"))
    }

    @Test fun safeMsg_removes_secrets_from_message() {
        val m = Iptv.safeMsg(IOException("Failed http://h.tld/pl.m3u?key=SECRET now"))
        assertEquals("Failed http://h.tld now", m)
        assertFalse(m.contains("SECRET"))
        assertEquals("IOException", Iptv.safeMsg(IOException()))
    }

    // ---------- сопоставление программы ----------

    @Test fun epg_matching_by_id_and_by_name() {
        val epg = Epg(emptyMap(), mapOf("первый" to "ch1"), mapOf("ch1" to "ch1"))
        assertEquals("ch1", Iptv.matchEid(epg, Channel(0, "CH1", "x", "", "", "g", "u", 0, "", "")))
        assertEquals("ch1", Iptv.matchEid(epg, Channel(0, "", "Первый HD", "", "", "g", "u", 0, "", "")))
        assertEquals("", Iptv.matchEid(epg, Channel(0, "", "Неизвестный", "", "", "g", "u", 0, "", "")))
        assertEquals("первыйhd", Iptv.norm("Первый HD!"))
    }

    // ---------- редиректы ----------

    @Test fun redirect_downgrade_is_detected() {
        assertTrue(Iptv.isDowngrade("https://a/x", "http://b/y"))
        assertTrue(Iptv.isDowngrade("HTTPS://a/x", "HTTP://b/y"))
        assertFalse(Iptv.isDowngrade("http://a/x", "https://b/y"))   // повышение защиты допустимо
        assertFalse(Iptv.isDowngrade("http://a/x", "http://b/y"))
        assertFalse(Iptv.isDowngrade("https://a/x", "https://b/y"))
    }

    @Test fun copyLimited_enforces_limit() {
        val ok = ByteArrayOutputStream()
        Iptv.copyLimited(ByteArrayInputStream(ByteArray(100)), ok, 100)
        assertEquals(100, ok.size())
        try { Iptv.copyLimited(ByteArrayInputStream(ByteArray(101)), ByteArrayOutputStream(), 100); fail() } catch (e: TooBigException) {}
    }
}
