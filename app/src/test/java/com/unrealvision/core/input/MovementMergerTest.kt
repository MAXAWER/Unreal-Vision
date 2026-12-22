package com.unrealvision.core.input

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MovementMergerTest {
    private val merger = MovementMerger()

    private fun add(time: Long, vararg events: Pair<Int, Int>) =
        merger.add(time, events.map { it.first }.toIntArray(), events.map { it.second }.toIntArray(), events.size)

    @Test
    fun `steps of a mouse are added up`() {
        assertTrue(add(1, rel(Ev.REL_X) to 2, rel(Ev.REL_Y) to -1))
        assertTrue(add(2, rel(Ev.REL_X) to 3))
        assertEquals(2, merger.timeNanos)
        assertArrayEquals(intArrayOf(rel(Ev.REL_X), 5, rel(Ev.REL_Y), -1), merger.take())
        assertFalse(merger.pending)
    }

    @Test
    fun `of a stick the last place counts`() {
        add(1, abs(Ev.ABS_X) to 100, abs(Ev.ABS_Y) to 7)
        add(2, abs(Ev.ABS_X) to 120)
        assertArrayEquals(intArrayOf(abs(Ev.ABS_X), 120, abs(Ev.ABS_Y), 7), merger.take())
    }

    @Test
    fun `a report with a button, a wheel or an arrow goes on as it is`() {
        add(1, rel(Ev.REL_X) to 1)
        assertFalse(add(2, rel(Ev.REL_X) to 1, key(Ev.BTN_LEFT) to 1))
        assertFalse(add(3, rel(Ev.REL_WHEEL) to 1))
        assertFalse(add(4, abs(Ev.ABS_HAT0X) to 1))
        assertArrayEquals("and leaves the rest alone", intArrayOf(rel(Ev.REL_X), 1), merger.take())
    }

    @Test
    fun `a serial number is no reason to hurry`() {
        assertTrue(add(1, Ev.id(4, 5) to 77, abs(Ev.ABS_X) to 1))
        assertArrayEquals(intArrayOf(abs(Ev.ABS_X), 1), merger.take())
    }
}
