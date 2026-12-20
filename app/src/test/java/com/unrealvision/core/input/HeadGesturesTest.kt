package com.unrealvision.core.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class HeadGesturesTest {
    /** Runs a rate profile at 120 Hz and returns the gestures seen. */
    private fun run(seconds: Double, pitch: (Double) -> Double, yaw: (Double) -> Double): List<HeadGestures.Gesture> {
        val detector = HeadGestures()
        val seen = ArrayList<HeadGestures.Gesture>()
        var t = 0.0
        while (t < seconds) {
            val g = detector.update(pitch(t), yaw(t), (1000 + t * 1000).toLong())
            if (g != HeadGestures.Gesture.NONE) seen += g
            t += 1.0 / 120
        }
        return seen
    }

    /** One swing of [amplitude] radians and back over [period] seconds, starting at [start]. */
    private fun swing(t: Double, start: Double, period: Double, amplitude: Double): Double {
        if (t < start || t > start + period) return 0.0
        // Angle = -A·sin²(πτ/T) → rate = -A·π/T·sin(2πτ/T): down first, then up.
        val tau = t - start
        return -amplitude * PI / period * sin(2 * PI * tau / period)
    }

    @Test
    fun aNodIsRecognised() {
        val seen = run(1.5, { swing(it, 0.2, 0.45, Math.toRadians(14.0)) }, { 0.0 })
        assertEquals(listOf(HeadGestures.Gesture.NOD), seen)
    }

    @Test
    fun aSlowLookDownAndUpIsNotANod() {
        val seen = run(3.0, { swing(it, 0.2, 2.0, Math.toRadians(25.0)) }, { 0.0 })
        assertTrue(seen.isEmpty())
    }

    @Test
    fun lookingDownAndStayingThereIsNotANod() {
        // Down fast, then nothing: no way back up.
        val seen = run(2.0, { t -> if (t in 0.2..0.35) -1.6 else 0.0 }, { 0.0 })
        assertTrue(seen.isEmpty())
    }

    @Test
    fun aShakeIsRecognised() {
        // Three swings left-right-left of ~15° each, 0.25 s apart.
        val seen = run(1.5, { 0.0 }, { t ->
            when {
                t in 0.2..0.35 -> 2.0
                t in 0.45..0.6 -> -2.0
                t in 0.7..0.85 -> 2.0
                else -> 0.0
            }
        })
        assertEquals(listOf(HeadGestures.Gesture.SHAKE), seen)
    }

    @Test
    fun turningToLookAndBackIsNotAShake() {
        val seen = run(2.0, { 0.0 }, { t ->
            when {
                t in 0.2..0.4 -> 2.0
                t in 0.9..1.1 -> -2.0
                else -> 0.0
            }
        })
        assertTrue(seen.isEmpty())
    }

    @Test
    fun walkingBobIsNotANod() {
        // Steps: ±1.5° pitch at 2 Hz (bigger bobbing is caught by the walk detector instead).
        val seen = run(5.0, { t -> Math.toRadians(1.5) * 2 * PI * 2 * kotlin.math.cos(2 * PI * 2 * t) }, { 0.0 })
        assertTrue(seen.isEmpty())
    }
}
