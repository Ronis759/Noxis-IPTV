package app.iptv.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelKeysTest {

    private fun c(name: String) = Channel(0, "", name, "", "", "Группа", "http://h/" + name, 0, "", "")

    /** Ключ — название; «#2», «#3» только у настоящих дублей, а не у всех подряд. */
    @Test fun assign_keys_by_name_not_by_position() {
        val chs = listOf(c("A"), c("B"), c("Кино"), c("C"), c("Кино"))
        Iptv.assignKeys(chs)
        assertEquals(listOf("A", "B", "Кино", "C", "Кино#2"), chs.map { it.okey })
    }

    /** Перестановка каналов в плейлисте не меняет ключи. */
    @Test fun reorder_does_not_change_keys() {
        val before = listOf(c("A"), c("B"), c("C"))
        Iptv.assignKeys(before)
        val after = listOf(c("C"), c("A"), c("B"))
        Iptv.assignKeys(after)
        assertEquals(listOf("A", "B", "C"), before.map { it.okey })
        assertEquals(listOf("C", "A", "B"), after.map { it.okey })
    }

    /** Старые ключи «название#номер в общем списке» находят каналы после перестановки. */
    @Test fun migrate_old_position_keys_after_reorder() {
        val fresh = listOf(c("C"), c("A"), c("B"))
        Iptv.assignKeys(fresh)
        val m = Iptv.migrateKeys(setOf("A#0", "B#1", "C#2"), fresh)
        assertEquals("A", m["A#0"])
        assertEquals("B", m["B#1"])
        assertEquals("C", m["C#2"])
    }

    /** Одноимённые каналы при миграции не сливаются: старые номера раздаются по порядку. */
    @Test fun migrate_keeps_duplicates_apart() {
        val fresh = listOf(c("Кино"), c("Кино"))
        Iptv.assignKeys(fresh)
        val m = Iptv.migrateKeys(setOf("Кино#3", "Кино#7"), fresh)
        assertEquals("Кино", m["Кино#3"])
        assertEquals("Кино#2", m["Кино#7"])
    }

    /** Уже устойчивые ключи не трогаем, а исчезнувшие каналы не выкидываем из настроек. */
    @Test fun migrate_skips_stable_and_unknown_keys() {
        val fresh = listOf(c("A"), c("B"))
        Iptv.assignKeys(fresh)
        val m = Iptv.migrateKeys(setOf("A", "B#5", "Удалён#9"), fresh)
        assertFalse("A" in m)
        assertEquals("B", m["B#5"])
        assertFalse("Удалён#9" in m)
    }

    /** Категории переезжают на новые ключи вместе с избранным. */
    @Test fun categories_keys_are_migrated() {
        val saved = ArrayList<Map<String, Set<String>>>()
        val cats = ChannelCategories(mapOf("Любимые" to setOf("A#0", "B#1"))) { saved.add(it) }
        val chs = listOf(c("B"), c("A"))
        Iptv.assignKeys(chs)
        val m = Iptv.migrateKeys(setOf("A#0", "B#1"), chs)
        assertTrue(cats.migrate(m))
        assertEquals(setOf("A", "B"), cats.channels("Любимые"))
        assertEquals(1, saved.size)
    }
}
