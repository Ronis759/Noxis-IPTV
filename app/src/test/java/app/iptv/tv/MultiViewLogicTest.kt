package app.iptv.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MultiViewLogicTest {
    private val all = listOf("Первый", "Второй", "Третий", "Четвёртый", "Пятый")

    @Test
    fun initialChannels_startsWithCurrent_thenFollowing() {
        assertEquals(
            listOf("Второй", "Первый", "Третий", "Четвёртый"),
            MultiViewLogic.initialChannels(all, "Второй", 4)
        )
    }

    @Test
    fun initialChannels_withoutCurrent_takesFirst() {
        assertEquals(listOf("Первый", "Второй"), MultiViewLogic.initialChannels(all, null, 2))
    }

    @Test
    fun initialChannels_currentAtEnd_fillsFromStart() {
        assertEquals(
            listOf("Пятый", "Первый", "Второй"),
            MultiViewLogic.initialChannels(all, "Пятый", 3)
        )
    }

    @Test
    fun fillWindows_addsMissingChannels_withoutDuplicates() {
        val filled = MultiViewLogic.fillWindows(listOf("Пятый", null, null, null), 4, all)
        assertEquals("Пятый", filled[0])
        assertEquals(4, filled.filterNotNull().size)
        assertEquals(filled.filterNotNull().toSet().size, filled.filterNotNull().size)
    }

    @Test
    fun neighbour_twoWindows_leftAndRight() {
        assertEquals(1, MultiViewLogic.neighbour(0, MultiViewLogic.KEY_RIGHT, 2))
        assertEquals(0, MultiViewLogic.neighbour(1, MultiViewLogic.KEY_LEFT, 2))
        assertNull(MultiViewLogic.neighbour(0, MultiViewLogic.KEY_LEFT, 2))
        assertNull(MultiViewLogic.neighbour(1, MultiViewLogic.KEY_DOWN, 2))
    }

    @Test
    fun neighbour_fourWindows_grid() {
        assertEquals(2, MultiViewLogic.neighbour(0, MultiViewLogic.KEY_DOWN, 4))
        assertEquals(1, MultiViewLogic.neighbour(3, MultiViewLogic.KEY_UP, 4))
        assertEquals(0, MultiViewLogic.neighbour(1, MultiViewLogic.KEY_LEFT, 4))
        assertNull(MultiViewLogic.neighbour(2, MultiViewLogic.KEY_LEFT, 4))
        assertNull(MultiViewLogic.neighbour(3, MultiViewLogic.KEY_RIGHT, 4))
    }

    @Test
    fun volumes_onlyActiveIsAudible() {
        assertEquals(listOf(0f, 1f, 0f, 0f), MultiViewLogic.volumes(1, 4))
        assertEquals(listOf(1f, 0f), MultiViewLogic.volumes(0, 2))
    }
}
