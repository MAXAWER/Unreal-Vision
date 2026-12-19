package com.unrealvision.core.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DwellClickerTest {
    private val dwell = DwellClicker().apply {
        dwellMs = 800L
        radius = 20f
        repeatMs = 400L
    }

    /** Holds the cursor at a point for [ms], one update every 10 ms; returns the click count. */
    private fun hold(x: Float, y: Float, from: Long, ms: Long, repeatable: Boolean = false): Int {
        var clicks = 0
        var t = from
        while (t <= from + ms) {
            if (dwell.update(x, y, t, active = true, repeatable = repeatable)) clicks++
            t += 10
        }
        return clicks
    }

    @Test
    fun aCursorThatNeverMovedDoesNotClick() {
        assertEquals(0, hold(100f, 100f, 0, 5000))
        assertEquals(0f, dwell.progress, 0f)
    }

    @Test
    fun arrivingAndRestingClicksOnce() {
        hold(100f, 100f, 0, 100)
        assertEquals(1, hold(400f, 300f, 110, 900))
        // Staying on the spot does not click again.
        assertEquals(0, hold(400f, 300f, 1020, 5000))
    }

    @Test
    fun theWaitStartsOverWhileTheCursorKeepsMoving() {
        hold(100f, 100f, 0, 100)
        var clicks = 0
        var x = 200f
        var t = 110L
        while (t < 4000) {
            if (dwell.update(x, 100f, t, active = true)) clicks++
            x += 5f
            t += 10
        }
        assertEquals(0, clicks)
    }

    @Test
    fun tremblingInsideTheRadiusStillClicks() {
        hold(100f, 100f, 0, 100)
        var clicks = 0
        var t = 110L
        while (t < 1100) {
            val wobble = if (t / 10 % 2 == 0L) 6f else -6f
            if (dwell.update(400f + wobble, 300f - wobble, t, active = true)) clicks++
            t += 10
        }
        assertEquals(1, clicks)
    }

    @Test
    fun progressShowsOnlyAfterTheLeadIn() {
        hold(100f, 100f, 0, 100)
        hold(400f, 300f, 110, 150)
        assertEquals(0f, dwell.progress, 0f)
        hold(400f, 300f, 270, 350)
        assertTrue(dwell.progress > 0.3f && dwell.progress < 1f)
    }

    @Test
    fun aSecondClickNeedsTheCursorToLeaveAndReturn() {
        hold(100f, 100f, 0, 100)
        assertEquals(1, hold(400f, 300f, 110, 900))
        // A small shift is not leaving.
        assertEquals(0, hold(410f, 300f, 1020, 2000))
        assertEquals(1, hold(500f, 300f, 3030, 900))
    }

    @Test
    fun repeatableTargetsKeepClicking() {
        hold(100f, 100f, 0, 100)
        val clicks = hold(400f, 300f, 110, 800 + 1300, repeatable = true)
        // One after the wait, then one every 400 ms.
        assertEquals(4, clicks)
    }

    @Test
    fun goingInactiveForgetsThePendingClick() {
        hold(100f, 100f, 0, 100)
        hold(400f, 300f, 110, 600)
        assertFalse(dwell.update(400f, 300f, 720, active = false))
        assertEquals(0f, dwell.progress, 0f)
        // Active again at the same spot: it has to arrive anew.
        assertEquals(0, hold(400f, 300f, 730, 3000))
    }
}
