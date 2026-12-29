package app.iptv.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlNamesTest {
    @Test fun saved_name_wins_over_custom() {
        // «Плейлисты» переименовали в «01», а в plnames осталось старое «Главная»
        assertEquals("01", PlNames.pick("01", "Главная"))
        assertEquals("Своё", PlNames.pick("", "Своё"))
        assertEquals("Своё", PlNames.pick("  ", " Своё "))
        assertNull(PlNames.pick("", ""))
        assertNull(PlNames.pick(null, null))
    }

    @Test fun saved_with_name_updates_existing_and_keeps_epg() {
        val old = "Открытые каналы\thttp://a/pl.m3u\t\nГлавная\thttp://b/pl.m3u\thttp://epg/b.xml"
        val res = PlNames.savedWithName(old, "http://b/pl.m3u", "01")
        assertEquals("Открытые каналы\thttp://a/pl.m3u\t\n01\thttp://b/pl.m3u\thttp://epg/b.xml", res)
    }

    @Test fun saved_with_name_adds_missing_and_clears_empty() {
        val old = "Главная\thttp://b/pl.m3u\thttp://epg/b.xml"
        assertEquals("Главная\thttp://b/pl.m3u\thttp://epg/b.xml\nНовый\thttp://c/pl.m3u\t",
            PlNames.savedWithName(old, "http://c/pl.m3u", "Новый"))
        assertEquals("\thttp://b/pl.m3u\thttp://epg/b.xml",
            PlNames.savedWithName(old, "http://b/pl.m3u", ""))
        // пустое имя для неизвестного ключа строку не добавляет
        assertEquals(old, PlNames.savedWithName(old, "http://x/pl.m3u", ""))
    }

    @Test fun custom_names_sync_replace_remove_and_clear() {
        val old = "http://a/pl.m3u\tОткрытые каналы\nhttp://b/pl.m3u\tГлавная"
        assertEquals("http://a/pl.m3u\tОткрытые каналы\nhttp://b/pl.m3u\t01",
            PlNames.namesWithCustom(old, "http://b/pl.m3u", "01"))
        assertEquals("http://a/pl.m3u\tОткрытые каналы",
            PlNames.namesWithCustom(old, "http://b/pl.m3u", ""))
        // смена ссылки: запись старого ключа убирается, новый ключ получает имя
        assertEquals("http://a/pl.m3u\tОткрытые каналы\nhttp://c/pl.m3u\t01",
            PlNames.namesWithCustom(old, "http://c/pl.m3u", "01", removeKey = "http://b/pl.m3u"))
        // перенос без имени: старый ключ убран, новый не добавляется
        assertEquals("http://a/pl.m3u\tОткрытые каналы",
            PlNames.namesWithCustom(old, "http://c/pl.m3u", "", removeKey = "http://b/pl.m3u"))
    }

    @Test fun clean_removes_tabs_and_newlines() {
        assertEquals("Имя плей листа", PlNames.clean(" Имя\tплей\nлиста "))
    }
}
