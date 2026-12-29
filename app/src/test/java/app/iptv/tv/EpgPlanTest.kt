package app.iptv.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class EpgPlanTest {
    private val shara = "https://st-eu.shara.tv/epg/epg.xml.gz"
    private val a = "https://server-a.example/pl.m3u"
    private val b = "https://server-b.example/pl.m3u"

    @Test fun general_falls_back_to_builtin_default() {
        assertEquals(DEFAULT_EPG, EpgPlan.general(null))
        assertEquals(DEFAULT_EPG, EpgPlan.general("   "))
        assertEquals("https://my.example/epg.xml", EpgPlan.general(" https://my.example/epg.xml "))
    }

    @Test fun builtin_epg_wins_over_common_and_manual() {
        // у плейлиста встроенная программа — используется она, даже если в настройках общий epgx или ручной адрес
        assertEquals(shara, EpgPlan.resolve(shara, "https://manual.example/epg.xml", DEFAULT_EPG))
        assertEquals(shara, EpgPlan.resolve(" $shara ", null, "https://common.example/epg.xml"))
    }

    @Test fun no_builtin_uses_common_or_manual_override() {
        // встроенной нет, общего адреса нет → встроенный по умолчанию
        assertEquals(DEFAULT_EPG, EpgPlan.resolve("", "", ""))
        // общий из настроек
        assertEquals("https://common.example/epg.xml", EpgPlan.resolve(null, null, "https://common.example/epg.xml"))
        // собственный ручной адрес плейлиста, отличный от общего
        assertEquals("https://own.example/epg.xml", EpgPlan.resolve("", "https://own.example/epg.xml", DEFAULT_EPG))
        // старый «мусор» синхронизации (общий адрес в слоте плейлиста) не перебивает общий
        assertEquals(DEFAULT_EPG, EpgPlan.resolve("", DEFAULT_EPG, ""))
        assertEquals("https://common.example/epg.xml", EpgPlan.resolve("", "https://common.example/epg.xml", "https://common.example/epg.xml"))
    }

    @Test fun multiple_playlists_each_use_their_own_or_common() {
        val builtIn = mapOf(a to shara)
        val manual = mapOf(a to "https://ignored.example/epg.xml", b to "")
        val m = EpgPlan.bySource(listOf(a, b), builtIn, manual, DEFAULT_EPG)
        assertEquals(shara, m[a])          // у первого — встроенная
        assertEquals(DEFAULT_EPG, m[b])    // у второго без встроенной — общий, а не адрес первого
    }

    @Test fun manual_used_for_playlist_without_builtin_only_for_itself() {
        val m = EpgPlan.bySource(listOf(a, b), emptyMap(), mapOf(a to "https://manual.example/epg.xml"), "https://common.example/epg.xml")
        assertEquals("https://manual.example/epg.xml", m[a])
        assertEquals("https://common.example/epg.xml", m[b])
    }
}
