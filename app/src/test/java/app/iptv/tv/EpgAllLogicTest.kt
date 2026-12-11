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
}
