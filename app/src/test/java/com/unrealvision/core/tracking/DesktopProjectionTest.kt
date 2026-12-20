package com.unrealvision.core.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopProjectionTest {
    private val focal = ScreenProjection.focalLength(1920, 1080, 46f)
    private val identity = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)

    private fun project(m: FloatArray, u: Double, v: Double): Pair<Double, Double> {
        val w = m[6] * u + m[7] * v + m[8]
        return (m[0] * u + m[1] * v + m[2]) / w to (m[3] * u + m[4] * v + m[5]) / w
    }

    @Test
    fun aPlaneFacedSquarelyIsShownPixelForPixel() {
        // A desktop at scene x 3000..4920 is the one in front: its centre lands mid-display.
        val m = FloatArray(9)
        ScreenProjection.planeToDisplay(identity, focal, 3960.0, 540.0, 1920, 1080, m)
        val (x, y) = project(m, 3960.0, 540.0)
        assertEquals(960.0, x, 1e-3)
        assertEquals(540.0, y, 1e-3)
        val (x2, _) = project(m, 3000.0, 540.0)
        assertEquals(0.0, x2, 1e-3)
    }

    @Test
    fun aPlaneTurnedRightAppearsOnTheRight() {
        val turned = ScreenProjection.turned(Math.toRadians(30.0), 0.0, DoubleArray(9))
        val m = FloatArray(9)
        ScreenProjection.planeToDisplay(turned, focal, 960.0, 540.0, 1920, 1080, m)
        val (x, y) = project(m, 960.0, 540.0)
        assertEquals(960.0 + focal * kotlin.math.tan(Math.toRadians(30.0)), x, 1e-2)
        assertEquals(540.0, y, 1e-2)
        assertTrue(ScreenProjection.facing(turned) < 1.0)
    }

    @Test
    fun aPlaneTurnedUpAppearsHigher() {
        val turned = ScreenProjection.turned(0.0, Math.toRadians(10.0), DoubleArray(9))
        val m = FloatArray(9)
        ScreenProjection.planeToDisplay(turned, focal, 960.0, 540.0, 1920, 1080, m)
        val (_, y) = project(m, 960.0, 540.0)
        assertTrue(y < 540.0)
    }

    @Test
    fun turnedAndMultipliedAgree() {
        val a = ScreenProjection.turned(0.3, 0.0, DoubleArray(9))
        val b = ScreenProjection.turned(-0.3, 0.0, DoubleArray(9))
        val product = ScreenProjection.multiply(a, b, DoubleArray(9))
        for (i in 0 until 9) assertEquals(identity[i], product[i], 1e-9)
    }

    @Test
    fun gazeOnAFacedPlaneIsItsCentre() {
        val out = FloatArray(2)
        assertTrue(ScreenProjection.gazeOnPlane(identity, focal, 3960.0, 540.0, 1.6, out))
        assertEquals(3960f, out[0], 1e-3f)
        assertEquals(540f, out[1], 1e-3f)
    }

    @Test
    fun slerpGoesPartWay() {
        val a = Quat()
        val b = Quat().setRotationVector(0.0, 0.4, 0.0)
        val half = Quat().setSlerp(a, b, 0.5)
        assertEquals(0.2, a.angleTo(half), 1e-9)
        assertEquals(0.2, half.angleTo(b), 1e-9)
    }
}
