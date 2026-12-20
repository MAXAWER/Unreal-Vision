package com.unrealvision.core.tracking

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class WalkDetectorTest {
    private fun feed(detector: WalkDetector, seconds: Double, vertical: (Double) -> Double) {
        var t = 0.0
        val dt = 0.001
        while (t < seconds) {
            detector.update(0.0, 1.0 + vertical(t), 0.0, dt)
            t += dt
        }
    }

    @Test
    fun stepsAreWalking() {
        val detector = WalkDetector()
        feed(detector, 4.0) { t -> 0.15 * sin(2 * PI * 1.8 * t) }
        assertTrue(detector.walking)
    }

    @Test
    fun sittingStillIsNot() {
        val detector = WalkDetector()
        feed(detector, 4.0) { t -> 0.004 * sin(2 * PI * 7.0 * t) }
        assertFalse(detector.walking)
    }

    @Test
    fun vehicleBuzzIsNot() {
        val detector = WalkDetector()
        // Strong but fast vibration, as in a car or a train.
        feed(detector, 4.0) { t -> 0.12 * sin(2 * PI * 25.0 * t) }
        assertFalse(detector.walking)
    }

    @Test
    fun aSingleNodIsNot() {
        val detector = WalkDetector()
        feed(detector, 3.0) { t -> if (t in 1.0..1.4) 0.2 * sin(2 * PI * 2.5 * (t - 1.0)) else 0.0 }
        assertFalse(detector.walking)
    }

    @Test
    fun walkingEndsAfterStopping() {
        val detector = WalkDetector()
        feed(detector, 4.0) { t -> 0.15 * sin(2 * PI * 1.8 * t) }
        assertTrue(detector.walking)
        feed(detector, 4.0) { 0.0 }
        assertFalse(detector.walking)
    }
}
