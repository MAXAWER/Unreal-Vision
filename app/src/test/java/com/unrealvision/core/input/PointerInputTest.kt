package com.unrealvision.core.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PointerBallisticsTest {

    @Test
    fun slowMovementIsScaledBySensitivityOnly() {
        val ballistics = PointerBallistics().apply { sensitivity = 3f; acceleration = 1f }
        ballistics.apply(dxDp = 0.2f, dyDp = -0.1f, dtMs = 8f)

        assertEquals(0.6f, ballistics.outDx, 1e-4f)
        assertEquals(-0.3f, ballistics.outDy, 1e-4f)
    }

    @Test
    fun fastMovementIsAmplified() {
        val ballistics = PointerBallistics().apply { sensitivity = 3f; acceleration = 1f }
        ballistics.apply(dxDp = 16f, dyDp = 0f, dtMs = 8f)

        assertEquals(16f * 3f * 3.5f, ballistics.outDx, 1e-2f)
    }

    @Test
    fun zeroAccelerationIsLinearAtAnySpeed() {
        val ballistics = PointerBallistics().apply { sensitivity = 2f; acceleration = 0f }
        ballistics.apply(dxDp = 40f, dyDp = 0f, dtMs = 8f)

        assertEquals(80f, ballistics.outDx, 1e-4f)
    }

    @Test
    fun gainNeverDecreasesWithSpeed() {
        val ballistics = PointerBallistics()
        var previous = 0f
        var speed = 0f
        while (speed < 2f) {
            val gain = ballistics.gainFor(speed)
            assertTrue("gain dropped at speed $speed", gain >= previous)
            previous = gain
            speed += 0.01f
        }
    }

    @Test
    fun zeroDurationDoesNotBlowUp() {
        val ballistics = PointerBallistics()
        ballistics.apply(dxDp = 1f, dyDp = 1f, dtMs = 0f)

        assertTrue(ballistics.outDx.isFinite() && ballistics.outDy.isFinite())
    }
}

class OneEuroFilterTest {

    @Test
    fun firstSampleIsPassedThrough() {
        assertEquals(42f, OneEuroFilter(minCutoff = 1f).filter(42f, 0.01f), 0f)
    }

    @Test
    fun constantSignalStaysConstant() {
        val filter = OneEuroFilter(minCutoff = 1f, beta = 0.1f)
        repeat(100) { assertEquals(5f, filter.filter(5f, 0.005f), 1e-5f) }
    }

    @Test
    fun stepIsApproachedMonotonicallyAndReached() {
        val filter = OneEuroFilter(minCutoff = 2f)
        filter.filter(0f, 0.005f)
        var previous = 0f
        repeat(2000) {
            val value = filter.filter(100f, 0.005f)
            // Allow for float rounding once the output sits on the target.
            assertTrue("overshoot or step back: $previous -> $value", value >= previous - 1e-3f && value <= 100f + 1e-3f)
            previous = value
        }
        assertEquals(100f, previous, 0.01f)
    }

    @Test
    fun lowerCutoffSmoothsMore() {
        val heavy = OneEuroFilter(minCutoff = 0.5f)
        val light = OneEuroFilter(minCutoff = 20f)
        heavy.filter(0f, 0.005f)
        light.filter(0f, 0.005f)

        assertTrue(heavy.filter(10f, 0.005f) < light.filter(10f, 0.005f))
    }

    @Test
    fun shiftMovesTheRememberedSignal() {
        val filter = OneEuroFilter(minCutoff = 1f)
        filter.filter(100f, 0.005f)
        filter.shift(-100f)

        assertEquals(0f, filter.filter(0f, 0.005f), 1e-5f)
    }
}

class AirMouseTest {
    private val dt = 0.005f

    private fun mouse(): AirMouse = AirMouse().apply {
        smoothing = 0f
        deadZone = 0f
        acceleration = 0f
        pixelsPerRadian = 1000f
    }

    /** Runs [steps] identical gyro samples and returns the summed cursor travel. */
    private fun AirMouse.run(wx: Float, wy: Float, wz: Float, steps: Int = 200): Pair<Float, Float> {
        var x = 0f
        var y = 0f
        repeat(steps) {
            updateFromPhoneGyro(wx, wy, wz, dt)
            x += outDx
            y += outDy
        }
        return x to y
    }

    @Test
    fun turningAFlatPhoneLeftMovesTheCursorLeft() {
        val (x, y) = mouse().run(wx = 0f, wy = 0f, wz = 1f)

        assertTrue("expected leftwards, got $x", x < -500f)
        assertEquals(0f, y, 1f)
    }

    @Test
    fun tippingAFlatPhoneUpMovesTheCursorUp() {
        val (x, y) = mouse().run(wx = 1f, wy = 0f, wz = 0f)

        assertEquals(0f, x, 1f)
        assertTrue("expected upwards, got $y", y < -500f)
    }

    @Test
    fun travelMatchesAngleTimesPixelsPerRadian() {
        // 1 rad/s for 1 s = 1 rad = 1000 px; the filter needs a little time to settle.
        val mouse = mouse()
        val (x, _) = mouse.run(wx = 0f, wy = 0f, wz = -1f, steps = 200)
        val (tail, _) = mouse.run(wx = 0f, wy = 0f, wz = 0f, steps = 400)

        assertEquals(1000f, x + tail, 5f)
    }

    @Test
    fun rollCompensationKeepsHorizontalHorizontal() {
        // Phone rolled a quarter turn: its X axis points up. A rotation about world-up is then a
        // rotation about the phone's X, which must still move the cursor sideways only.
        val mouse = mouse().apply { setGravity(9.81f, 0f, 0f) }
        val (x, y) = mouse.run(wx = 1f, wy = 0f, wz = 0f)

        assertTrue("expected sideways movement, got $x", abs(x) > 500f)
        assertEquals(0f, y, 1f)
    }

    @Test
    fun rollCompensationKeepsVerticalVertical() {
        // Same grip; tipping the top edge up is now a rotation about the phone's -Z.
        val mouse = mouse().apply { setGravity(9.81f, 0f, 0f) }
        val (x, y) = mouse.run(wx = 0f, wy = 0f, wz = -1f)

        assertEquals(0f, x, 1f)
        assertTrue("expected upwards, got $y", y < -500f)
    }

    @Test
    fun withoutCompensationThePhoneAxesAreUsed() {
        val mouse = mouse().apply { rollCompensation = false; setGravity(9.81f, 0f, 0f) }
        val (x, y) = mouse.run(wx = 1f, wy = 0f, wz = 0f)

        assertEquals(0f, x, 1f)
        assertTrue(y < -500f)
    }

    @Test
    fun pointingStraightUpFallsBackToPhoneAxes() {
        // Top edge towards the sky: "up" is along the pointing direction, the horizontal axis is undefined.
        val mouse = mouse().apply { setGravity(0f, 9.81f, 0f) }
        val (x, y) = mouse.run(wx = 0f, wy = 0f, wz = 1f)

        assertTrue(x < -500f)
        assertEquals(0f, y, 1f)
    }

    @Test
    fun tremorInsideTheDeadZoneIsIgnored() {
        val mouse = mouse().apply { deadZone = 0.05f }
        val (x, y) = mouse.run(wx = 0.04f, wy = 0f, wz = -0.04f)

        assertEquals(0f, x, 1e-3f)
        assertEquals(0f, y, 1e-3f)
    }

    @Test
    fun invertFlipsTheAxis() {
        val normal = mouse().run(wx = 1f, wy = 0f, wz = 1f)
        val inverted = mouse().apply { invertX = true; invertY = true }.run(wx = 1f, wy = 0f, wz = 1f)

        assertEquals(-normal.first, inverted.first, 1e-2f)
        assertEquals(-normal.second, inverted.second, 1e-2f)
    }

    /** Total travel for one second of rotation, including what the filter delivers after it stops. */
    private fun AirMouse.settledTravel(wz: Float): Float =
        run(wx = 0f, wy = 0f, wz = wz).first + run(wx = 0f, wy = 0f, wz = 0f, steps = 400).first

    @Test
    fun sensitivityScalesTravel() {
        val base = mouse().settledTravel(wz = 1f)
        val doubled = mouse().apply { sensitivityX = 2f }.settledTravel(wz = 1f)

        assertEquals(-1000f, base, 2f)
        assertEquals(-2000f, doubled, 2f)
    }

    @Test
    fun smoothingDelaysButDoesNotLoseMovement() {
        val mouse = mouse().apply { smoothing = 1f }
        val (during, _) = mouse.run(wx = 0f, wy = 0f, wz = -1f, steps = 200)
        val (after, _) = mouse.run(wx = 0f, wy = 0f, wz = 0f, steps = 4000)

        assertTrue("smoothing should lag behind", during < 1000f)
        assertEquals(1000f, during + after, 10f)
    }

    @Test
    fun aGapInTheStreamProducesNoJump() {
        val mouse = mouse()
        mouse.updateFromPhoneGyro(0f, 0f, 5f, 2f)

        assertEquals(0f, mouse.outDx, 0f)
        assertEquals(0f, mouse.outDy, 0f)
    }

    @Test
    fun headRatesMoveTheCursorTheSameWay() {
        val mouse = mouse()
        var x = 0f
        var y = 0f
        repeat(200) {
            mouse.updateFromRates(yawRate = 1f, pitchRate = 1f, dt = dt)
            x += mouse.outDx
            y += mouse.outDy
        }

        assertTrue(x < -500f)
        assertTrue(y < -500f)
    }

    @Test
    fun longSessionsStayPrecise() {
        // Far beyond the internal re-centring limit; output must stay a clean relative delta.
        val mouse = mouse().apply { pixelsPerRadian = 1_000_000f }
        var total = 0.0
        repeat(2000) {
            mouse.updateFromPhoneGyro(0f, 0f, -1f, dt)
            total += mouse.outDx
            assertTrue(mouse.outDx >= 0f && mouse.outDx < 6000f)
        }
        assertEquals(2000 * dt * 1_000_000.0, total, 20_000.0)
    }
}
