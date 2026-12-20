package com.unrealvision.core.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestTrackerTest {
    private val rest = RestTracker().apply {
        radius = 20f
        restMs = 300L
    }

    @Test
    fun nothingIsKnownAtFirst() {
        assertFalse(rest.known)
        rest.at(500f, 400f, 0)
        // Still there; whether it stays is not known yet.
        assertFalse(rest.known)
    }

    @Test
    fun aPlaceStayedAtIsRememberedOnceTheCursorLeavesIt() {
        rest.at(500f, 400f, 0)
        // Told nothing for two seconds: the cursor did not move.
        rest.at(900f, 400f, 2000)
        assertTrue(rest.known)
        assertEquals(500f, rest.x, 0f)
        assertEquals(400f, rest.y, 0f)
    }

    @Test
    fun placesPassedOverOnTheWayAreNot() {
        rest.at(1500f, 400f, 0)
        // A sweep to the left edge, 60 px every 16 ms.
        var x = 1440f
        var t = 1000L
        while (x > 0f) {
            rest.at(x, 400f, t)
            x -= 60f
            t += 16
        }
        rest.away(t)
        assertTrue(rest.known)
        assertEquals(1500f, rest.x, 0f)
    }

    @Test
    fun tremblingInsideTheRadiusIsStaying() {
        var t = 0L
        while (t < 1000) {
            rest.at(if (t / 16 % 2 == 0L) 506f else 494f, 400f, t)
            t += 16
        }
        rest.away(t)
        assertTrue(rest.known)
        assertEquals(506f, rest.x, 0f)
    }

    @Test
    fun timeSpentAwayDoesNotCount() {
        rest.at(500f, 400f, 0)
        // Onto the dock after a moment too short to count, and a long while there.
        rest.away(100)
        rest.at(520f, 410f, 5000)
        rest.at(900f, 400f, 5100)
        assertFalse(rest.known)
    }

    @Test
    fun aLaterPlaceReplacesAnEarlierOne() {
        rest.at(500f, 400f, 0)
        rest.at(900f, 700f, 1000)
        rest.away(2000)
        assertEquals(900f, rest.x, 0f)
        assertEquals(700f, rest.y, 0f)
    }

    @Test
    fun clearingForgetsThePlace() {
        rest.at(500f, 400f, 0)
        rest.away(1000)
        assertTrue(rest.known)
        rest.clear()
        assertFalse(rest.known)
        // And what was being followed with it.
        rest.at(900f, 400f, 5000)
        assertFalse(rest.known)
    }
}
