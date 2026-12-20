package com.unrealvision.core.tracking

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class PoseRecenterTest {
    private fun yawPitch(yaw: Double, pitch: Double): Quat {
        val y = Quat(cos(yaw / 2), 0.0, sin(yaw / 2), 0.0)
        val p = Quat(cos(pitch / 2), sin(pitch / 2), 0.0, 0.0)
        return Quat().setProduct(y, p)
    }

    @Test
    fun theHeadingAtRecentringBecomesStraightAhead() {
        val recenter = PoseRecenter()
        val out = Quat()
        recenter.apply(yawPitch(1.0, 0.0), out)
        assertEquals(0.0, out.angleTo(Quat()), 1e-9)
    }

    @Test
    fun tiltIsKeptWhileTheHeadingIsTakenOut() {
        val recenter = PoseRecenter()
        val out = Quat()
        recenter.apply(yawPitch(0.7, 0.3), out)
        // Only the pitch remains: the view still looks up by 0.3 rad.
        val view = out.rotate(doubleArrayOf(0.0, 0.0, -1.0))
        assertEquals(sin(0.3), view[1], 1e-9)
        assertEquals(0.0, view[0], 1e-9)
    }

    @Test
    fun laterTurnsAreCountedFromTheNewFront() {
        val recenter = PoseRecenter()
        val out = Quat()
        recenter.apply(yawPitch(0.5, 0.0), out)
        recenter.apply(yawPitch(0.8, 0.0), out)
        val view = out.rotate(doubleArrayOf(0.0, 0.0, -1.0))
        assertEquals(-sin(0.3), view[0], 1e-9)
    }
}
