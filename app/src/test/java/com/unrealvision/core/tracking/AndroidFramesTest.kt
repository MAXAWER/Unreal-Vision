package com.unrealvision.core.tracking

import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidFramesTest {
    private fun rotate(q: DoubleArray, v: DoubleArray): DoubleArray {
        val rotation = Quat(q[3], q[0], q[1], q[2])
        return rotation.rotate(v.copyOf())
    }

    @Test
    fun theHeadsUpIsAndroidsUp() {
        val out = AndroidFrames.toAndroidWorld(Quat(), DoubleArray(4))
        val up = rotate(out, doubleArrayOf(0.0, 1.0, 0.0))
        assertEquals(0.0, up[0], 1e-9)
        assertEquals(0.0, up[1], 1e-9)
        assertEquals(1.0, up[2], 1e-9)
    }

    @Test
    fun lookingAheadIsLookingAlongAndroidsNorth() {
        val out = AndroidFrames.toAndroidWorld(Quat(), DoubleArray(4))
        // The screen faces the wearer: the device's −z is where the wearer looks.
        val view = rotate(out, doubleArrayOf(0.0, 0.0, -1.0))
        assertEquals(1.0, view[1], 1e-9)
    }

    @Test
    fun turningLeftTurnsTowardsTheWest() {
        val half = Math.toRadians(45.0)
        val left = Quat(kotlin.math.cos(half), 0.0, kotlin.math.sin(half), 0.0)
        val out = AndroidFrames.toAndroidWorld(left, DoubleArray(4))
        val view = rotate(out, doubleArrayOf(0.0, 0.0, -1.0))
        assertEquals(-1.0, view[0], 1e-9)
        assertEquals(0.0, view[1], 1e-9)
    }
}
