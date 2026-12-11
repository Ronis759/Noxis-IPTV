package app.iptv.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class EpgAllLogicTest {
    private val progs = listOf(
        Prog(0, 1800, "Передача 1"),
        Prog(1800, 3600, "Передача 2"),
        Prog(3600, 7200, "Передача 3"),
        Prog(7200, 10800, "Передача 4")
    )

    @Test
    fun blocks_cutAtWindowEdges() {
        val b = EpgAllLogic.blocks(progs, 900, 3600)
        assertEquals(3, b.size)
        assertEquals(900L, b[0].from)
        assertEquals(1800L, b[0].to)
        assertEquals(1800L, b[1].from)
        assertEquals(3600L, b[1].to)
        assertEquals(4500L, b[2].to)
    }

    @Test
    fun blocks_emptyProgram() {
        assertEquals(emptyList<Any>(), EpgAllLogic.blocks(emptyList(), 0, 3600))
    }

    @Test
    fun blocks_outOfWindow_excluded() {
        assertEquals(1, EpgAllLogic.blocks(progs, 7200, 1800).size)
        assertEquals(0, EpgAllLogic.blocks(progs, 20000, 1800).size)
    }

    @Test
    fun currentIndex_insideAndFuture() {
        assertEquals(1, EpgAllLogic.currentIndex(progs, 2000))
        assertEquals(2, EpgAllLogic.currentIndex(progs, 4000))
        assertEquals(3, EpgAllLogic.currentIndex(progs, 50000))
    }

    @Test
    fun scroll_stepAndMinBound() {
        assertEquals(1800L, EpgAllLogic.scroll(0, 1, 9000, 0))
        assertEquals(1800L, EpgAllLogic.scroll(3600, -1, 9000, 0))
        assertEquals(0L, EpgAllLogic.scroll(900, -1, 9000, 0))
    }

    @Test
    fun centerOn_neverBeforeMin() {
        assertEquals(0L, EpgAllLogic.centerOn(Prog(0, 1800, "a"), 9000L, 0L))
        assertEquals(3600L, EpgAllLogic.centerOn(Prog(7200, 9000, "b"), 9000L, 900L))
    }

    @Test
    fun hhmm() {
        assertEquals("10:00", EpgAllLogic.hhmm(36000))
        assertEquals("23:30", EpgAllLogic.hhmm(84600))
    }

    @Test
    fun hhmm_withTimezoneOffset() {
        // UTC+3: как локальные часы приложения.
        assertEquals("13:00", EpgAllLogic.hhmm(36000, 10800))
        assertEquals("23:30", EpgAllLogic.hhmm(73800, 10800))
        // Переход через полночь.
        assertEquals("02:30", EpgAllLogic.hhmm(84600, 10800))
        // Отрицательное смещение (UTC-5).
        assertEquals("05:00", EpgAllLogic.hhmm(36000, -18000))
    }

    @Test
    fun neighbor_movesWithinListAndStopsAtEdges() {
        assertEquals(progs[1], EpgAllLogic.neighbor(progs, progs[0], 1, 0))
        assertEquals(progs[0], EpgAllLogic.neighbor(progs, progs[1], -1, 0))
        assertEquals(progs[0], EpgAllLogic.neighbor(progs, progs[0], -1, 0))
        assertEquals(progs[3], EpgAllLogic.neighbor(progs, progs[3], 1, 0))
    }

    @Test
    fun neighbor_whenNothingSelected_usesCurrent() {
        assertEquals(progs[1], EpgAllLogic.neighbor(progs, null, 1, 2000))
    }

    @Test
    fun reveal_bringsProgramIntoView() {
        assertEquals(1800L, EpgAllLogic.reveal(Prog(9000, 10800, "a"), 0, 9000, 0))
        assertEquals(0L, EpgAllLogic.reveal(Prog(0, 1800, "a"), 1800, 9000, 0))
        assertEquals(1800L, EpgAllLogic.reveal(Prog(0, 1800, "a"), 1800, 9000, 1800))
        assertEquals(3600L, EpgAllLogic.reveal(Prog(0, 1800, "a"), 5000, 9000, 3600))
    }

    @Test
    fun centerOnTime_centersAndRespectsMin() {
        // «Сейчас» ровно по центру окна: start = now - span/2.
        assertEquals(5500L, EpgAllLogic.centerOnTime(10000, 9000, 0))
        // В начале отсчёта не уходим раньше minStart — полоса остаётся видна.
        assertEquals(0L, EpgAllLogic.centerOnTime(1000, 9000, 0))
        assertEquals(2000L, EpgAllLogic.centerOnTime(1000, 9000, 2000))
    }

    @Test
    fun descScroll_clampsToRange() {
        // Влезает 5 строк из 12: максимум 7, листаем страницами по 5.
        assertEquals(7, EpgAllLogic.descMaxScroll(12, 5))
        assertEquals(0, EpgAllLogic.descMaxScroll(3, 5))
        assertEquals(5, EpgAllLogic.clampScroll(5, 12, 5))
        assertEquals(7, EpgAllLogic.clampScroll(9, 12, 5))
        assertEquals(0, EpgAllLogic.clampScroll(-2, 12, 5))
    }

    @Test
    fun minutes_roundsUp() {
        assertEquals(30, EpgAllLogic.minutes(Prog(0, 1800, "a")))
        assertEquals(46, EpgAllLogic.minutes(Prog(0, 2701, "a")))
    }
}
