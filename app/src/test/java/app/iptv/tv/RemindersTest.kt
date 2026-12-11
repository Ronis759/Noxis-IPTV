package app.iptv.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemindersTest {
    private val a = Reminders.Item("Кино", 1000, 2000, "Канал 1", "Фильм")
    private val b = Reminders.Item("Кино#2", 3000, 4000, "Канал 2", "Новости")

    @Test fun encode_decode_roundtrip() {
        val x = Reminders.Item("Кино\t#2", 10, 20, "Канал\\1", "Название\nв две строки")
        val auto = Reminders.Item("Спорт", 7000, 8000, "Канал 3", "Матч", auto = true)
        val list = listOf(a, b, x, auto)
        assertEquals(list, Reminders.decode(Reminders.encode(list)))
        // Старая запись без шестого поля читается как обычное напоминание.
        assertEquals(listOf(a), Reminders.decode("Кино\t1000\t2000\tКанал 1\tФильм"))
    }

    @Test fun empty_and_broken_lines_are_skipped() {
        assertEquals(emptyList<Reminders.Item>(), Reminders.decode(""))
        assertEquals(emptyList<Reminders.Item>(), Reminders.decode("мусор\n1\t2"))
        assertEquals(listOf(a), Reminders.decode(Reminders.encode(listOf(a)) + "\nбитая строка"))
        // конец раньше начала — напоминание не читаем
        assertEquals(emptyList<Reminders.Item>(), Reminders.decode("Кино\t100\t50\tКанал\tПередача"))
    }

    @Test fun toggle_adds_then_removes_same_program() {
        var l = Reminders.toggle(emptyList(), a)
        assertEquals(listOf(a), l)
        assertTrue(Reminders.contains(l, "Кино", 1000))
        l = Reminders.toggle(l, a)
        assertTrue(l.isEmpty())
        assertFalse(Reminders.contains(l, "Кино", 1000))
    }

    @Test fun toggle_same_channel_different_time_is_separate() {
        val later = a.copy(s = 5000, e = 6000)
        val l = Reminders.toggle(Reminders.toggle(emptyList(), a), later)
        assertEquals(listOf(a, later), l)
    }

    @Test fun alive_drops_only_finished() {
        assertEquals(listOf(a, b), Reminders.alive(listOf(a, b), 1500))
        assertEquals(listOf(b), Reminders.alive(listOf(a, b), 2500))
        assertTrue(Reminders.alive(listOf(a, b), 5000).isEmpty())
    }

    @Test fun due_contains_only_started_and_still_running() {
        assertEquals(listOf(a), Reminders.due(listOf(a, b), 1500))
        assertTrue(Reminders.due(listOf(a, b), 500).isEmpty())
        assertTrue(Reminders.due(listOf(a, b), 2500).isEmpty())
        // наступило несколько — по времени начала
        val early = Reminders.Item("Утро", 900, 1600, "Канал", "Ранняя")
        assertEquals(listOf(early, a), Reminders.due(listOf(a, early), 1500))
    }
}
