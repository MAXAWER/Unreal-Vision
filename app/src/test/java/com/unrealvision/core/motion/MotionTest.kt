package com.unrealvision.core.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

class MotionTest {
    private fun run(spring: Spring, target: Double, seconds: Double, response: Double, damping: Double, step: Double = 1 / 120.0): List<Double> {
        val seen = ArrayList<Double>()
        var t = 0.0
        while (t < seconds - 1e-9) {
            seen += spring.step(target, step, response, damping)
            t += step
        }
        return seen
    }

    @Test
    fun everyDampingArrivesAndRests() {
        for (damping in listOf(0.3, 0.6, 0.86, 1.0, 1.4)) {
            val spring = Spring(0.0)
            run(spring, 1.0, 4.0, 0.4, damping)
            assertTrue("damping $damping: ${spring.value}", spring.rests(1.0, 1e-3))
        }
    }

    @Test
    fun goesTooFarOnlyAsMuchAsItsDampingSays() {
        val damping = 0.5
        val peak = run(Spring(0.0), 1.0, 1.0, 0.4, damping, 1 / 2000.0).max()
        assertEquals(1 + exp(-damping * PI / sqrt(1 - damping * damping)), peak, 1e-4)
        assertTrue(run(Spring(0.0), 1.0, 2.0, 0.4, 1.0).max() <= 1.0)
        assertTrue(run(Spring(0.0), 1.0, 2.0, 0.4, 1.5).max() <= 1.0)
    }

    @Test
    fun theFrameRateDoesNotMatter() {
        for (damping in listOf(0.58, 1.0, 1.3)) {
            val coarse = Spring(0.0).also { it.velocity = 3.0 }
            val fine = Spring(0.0).also { it.velocity = 3.0 }
            run(coarse, 1.0, 0.2, 0.4, damping, 0.05)
            run(fine, 1.0, 0.2, 0.4, damping, 0.001)
            assertEquals(fine.value, coarse.value, 1e-9)
            assertEquals(fine.velocity, coarse.velocity, 1e-8)
        }
    }

    @Test
    fun velocityIsTheSlopeOfTheValue() {
        for (damping in listOf(0.4, 1.0, 1.8)) {
            val spring = Spring(0.2).also { it.velocity = -2.0 }
            spring.step(1.0, 0.07, 0.35, damping)
            val from = spring.value
            val speed = spring.velocity
            spring.step(1.0, 1e-6, 0.35, damping)
            assertEquals(speed, (spring.value - from) / 1e-6, 1e-3)
        }
    }

    @Test
    fun aNewTargetKeepsTheSpeed() {
        val spring = Spring(0.0)
        run(spring, 1.0, 0.1, 0.4, 0.8)
        val speed = spring.velocity
        assertTrue(speed > 1)
        // Sent back in mid-flight it still goes on a little before it turns.
        val before = spring.value
        spring.step(0.0, 1 / 120.0, 0.4, 0.8)
        assertTrue(spring.value > before)
        assertTrue(spring.velocity < speed)
    }

    @Test
    fun aGlidingFingerIsMeasuredThroughItsJitter() {
        val meter = GestureVelocity()
        for (i in 0..20) meter.add(1000L + i * 8, i * 8 * 1.2 + if (i % 2 == 0) 1.0 else -1.0)
        assertEquals(1200.0, meter.velocity(1160), 40.0)
        // Held still before it is let go.
        assertEquals(0.0, meter.velocity(1260), 0.0)
        meter.reset()
        assertEquals(0.0, meter.velocity(1260), 0.0)
    }

    @Test
    fun oldPlacesDoNotCount() {
        val meter = GestureVelocity(windowMs = 60)
        for (i in 0..10) meter.add(i * 10L, -i * 50.0)
        for (i in 1..10) meter.add(100L + i * 10, -500.0 + i * 5.0)
        assertEquals(500.0, meter.velocity(200), 1e-6)
    }

    @Test
    fun rubberGivesLessAndLess() {
        assertEquals(0.0, GestureVelocity.rubber(0.0, 300.0), 0.0)
        val near = GestureVelocity.rubber(50.0, 300.0)
        val far = GestureVelocity.rubber(500.0, 300.0)
        assertTrue(near in 20.0..30.0)
        assertTrue(far > near && far < 300)
        assertEquals(-near, GestureVelocity.rubber(-50.0, 300.0), 1e-12)
        assertEquals(249.0, GestureVelocity.glide(1000.0), 1.0)
    }

    @Test
    fun theDockSwellsAroundThePointerAndStaysPut() {
        val scales = DoubleArray(5)
        val shifts = DoubleArray(5)
        Magnify.row(5, 48.0, 120.0, 0.3, 1.7, scales, shifts)
        assertEquals(1.3, scales[2], 1e-9)
        assertEquals(0.0, shifts[2], 1e-9)
        assertEquals(scales[1], scales[3], 1e-9)
        assertTrue(scales[1] > 1 && scales[1] < scales[2])
        assertEquals(1.0, scales[0], 1e-9)
        // Neighbours make room: no two overlap more than they did.
        for (i in 0 until 4) {
            val right = (i + 0.5) * 48 + shifts[i] + 24 * scales[i]
            val left = (i + 1.5) * 48 + shifts[i + 1] - 24 * scales[i + 1]
            assertEquals(left, right, 1e-9)
        }
        // The spot under the pointer does not move, wherever it is.
        for (x in 1..239) {
            Magnify.row(5, 48.0, x.toDouble(), 0.3, 1.7, scales, shifts)
            val i = x / 48
            val at = (i + 0.5) * 48 + shifts[i] + (x - (i + 0.5) * 48) * scales[i]
            assertTrue("$x: $at", abs(at - x) < 1e-9)
        }
        Magnify.row(5, 48.0, Double.NaN, 0.3, 1.7, scales, shifts)
        assertTrue(scales.all { it == 1.0 } && shifts.all { it == 0.0 })
    }
}
