package com.unrealvision.core.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MouseInputTest {
    private val seen = Recorder()
    private val fine = setOf(Ev.REL_X, Ev.REL_Y, Ev.REL_WHEEL, Ev.REL_HWHEEL, Ev.REL_WHEEL_HI_RES, Ev.REL_HWHEEL_HI_RES)

    private fun mouse(rels: Set<Int> = fine) = MouseInput(node(rels = rels), MouseBallistics().apply { speed = 1f }, seen)

    private fun MouseInput.report(timeMs: Long, vararg events: Pair<Int, Int>) =
        onFrame(timeMs * 1_000_000, events.map { it.first }.toIntArray(), events.map { it.second }.toIntArray(), events.size)

    @Test
    fun `slow movement goes pixel by pixel`() {
        mouse().report(1, rel(Ev.REL_X) to 2, rel(Ev.REL_Y) to 0)
        assertEquals(listOf("move 2.0 0.0"), seen.take())
    }

    @Test
    fun `a click belongs to where the movement of the same report ended`() {
        mouse().report(1, key(Ev.BTN_LEFT) to 1, rel(Ev.REL_X) to 1)
        assertEquals(listOf("move 1.0 0.0", "press PRIMARY"), seen.take())
    }

    @Test
    fun `the wheel is counted once although it is reported twice`() {
        mouse().report(1, rel(Ev.REL_WHEEL) to 1, rel(Ev.REL_WHEEL_HI_RES) to 120)
        assertEquals(listOf("scroll 0.00 1.00"), seen.take())
        mouse(fine - Ev.REL_WHEEL_HI_RES).report(1, rel(Ev.REL_WHEEL) to -1)
        assertEquals(listOf("scroll 0.00 -1.00"), seen.take())
    }

    @Test
    fun `a wheel tilted to the right scrolls to the right`() {
        mouse().report(1, rel(Ev.REL_HWHEEL_HI_RES) to 60)
        assertEquals(listOf("scroll -0.50 0.00"), seen.take())
    }

    @Test
    fun `all three buttons are buttons, and the side one goes back`() {
        val mouse = mouse()
        mouse.report(1, key(Ev.BTN_RIGHT) to 1)
        mouse.report(2, key(Ev.BTN_RIGHT) to 0)
        mouse.report(3, key(Ev.BTN_MIDDLE) to 1)
        mouse.report(4, key(Ev.BTN_MIDDLE) to 0)
        mouse.report(5, key(Ev.BTN_SIDE) to 1)
        mouse.report(6, key(Ev.BTN_SIDE) to 0)
        assertEquals(listOf("press SECONDARY", "release SECONDARY", "press MIDDLE", "release MIDDLE", "BACK 0"), seen.take())
    }

    @Test
    fun `a mouse that goes away lets go`() {
        val mouse = mouse()
        mouse.report(1, key(Ev.BTN_LEFT) to 1)
        seen.take()
        mouse.release()
        mouse.release()
        assertEquals(listOf("release PRIMARY"), seen.take())
    }

    @Test
    fun `fast movement goes further, and never without end`() {
        val ballistics = MouseBallistics().apply { speed = 1f }
        repeat(50) { ballistics.apply(1f, 0f, 4f) }
        assertEquals(1f, ballistics.outX)
        repeat(50) { ballistics.apply(60f, 0f, 4f) }
        assertTrue(ballistics.outX in 143f..144.1f)
    }
}
