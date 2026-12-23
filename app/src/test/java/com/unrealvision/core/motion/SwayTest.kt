package com.unrealvision.core.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class SwayTest {
    private val sway = Sway()

    /** Holds the phone turned by [degrees] to the side for [seconds]. */
    private fun hold(degrees: Double, seconds: Double): Double {
        val a = Math.toRadians(degrees)
        var most = 0.0
        repeat((seconds * 60).toInt()) {
            sway.feel(9.81 * sin(a), 9.81 * 0.5 * cos(a), 9.81, 1 / 60.0)
            if (abs(sway.x) > abs(most)) most = sway.x
        }
        return most
    }

    @Test
    fun aStillHandLeavesThePictureAlone() {
        assertEquals(0.0, hold(25.0, 3.0), 1e-9)
        assertFalse(sway.feel(9.81 * sin(Math.toRadians(25.0)), 9.81 * 0.5 * cos(Math.toRadians(25.0)), 9.81, 1 / 60.0))
    }

    @Test
    fun turningLeansItAndTheNewPositionBecomesTheMiddle() {
        hold(0.0, 1.0)
        val most = hold(10.0, 1.0)
        assertTrue("$most", most in 0.4..1.0)
        hold(10.0, 15.0)
        assertEquals(0.0, sway.x, 0.01)
    }

    @Test
    fun itNeverLeansFurtherThanItsEnd() {
        hold(-80.0, 1.0)
        assertTrue(hold(80.0, 1.0) <= 1.0)
    }

    @Test
    fun aSensorThatSaysNothingMovesNothing() {
        assertFalse(sway.feel(0.0, 0.0, 0.0, 0.01))
        assertEquals(0.0, sway.x, 0.0)
    }
}
