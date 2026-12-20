package com.unrealvision.core.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan
import kotlin.math.tan

class ViewGeometryTest {

    private val focal = ScreenProjection.focalLength(1920, 1080, 46f)

    @Test
    fun aHundredInchScreenThreeMetresAwayFillsTheGlassesAsTheyAre() {
        assertEquals(1.0, ViewGeometry.sizeFactor(100f, 3f, 46f), 0.01)
    }

    @Test
    fun doubleTheDiagonalAtTheSameDistanceLooksTwiceAsLarge() {
        val one = ViewGeometry.sizeFactor(100f, 3f, 46f)
        val two = ViewGeometry.sizeFactor(200f, 3f, 46f)
        // Angular size grows a little less than the diagonal; the factor is tan-based.
        assertEquals(2.0, two / one, 0.001)
    }

    @Test
    fun movingTheSameScreenAwayMakesItSmaller() {
        assertTrue(ViewGeometry.sizeFactor(100f, 6f, 46f) < ViewGeometry.sizeFactor(100f, 3f, 46f))
        assertEquals(0.5, ViewGeometry.sizeFactor(100f, 6f, 46f), 0.01)
    }

    @Test
    fun theFactorIsClampedToWhatCanBeDrawn() {
        assertEquals(ViewGeometry.MAX_SIZE_FACTOR, ViewGeometry.sizeFactor(1000f, 0.3f, 46f), 1e-9)
        assertEquals(ViewGeometry.MIN_SIZE_FACTOR, ViewGeometry.sizeFactor(10f, 50f, 46f), 1e-9)
    }

    @Test
    fun noDisparityAtTheDistanceBothEyesAlreadyMeet() {
        assertEquals(0.0, ViewGeometry.disparityPixels(focal, 63f, 3f, 3f), 1e-9)
    }

    @Test
    fun aNearerScreenShiftsTheLeftEyesPictureToTheRight() {
        val near = ViewGeometry.disparityPixels(focal, 63f, 1f, 3f)
        val far = ViewGeometry.disparityPixels(focal, 63f, 10f, 3f)
        assertTrue(near > 0)
        assertTrue(far < 0)
        // Half the eye distance seen from one metre, less what the optics already converge.
        val expected = focal * (tan(atan(0.0315 / 1.0)) - 0.0315 / 3.0)
        assertEquals(expected, near, 0.5)
    }

    @Test
    fun theSceneFocalLengthPutsTheScreenAtTheChosenSize() {
        assertEquals(focal / 2.0, ViewGeometry.sceneFocal(focal, 2.0), 1e-9)
        assertEquals(focal, ViewGeometry.sceneFocal(focal, 1.0), 1e-9)
    }

    @Test
    fun theDiagonalShownForAGivenFactorRoundTrips() {
        val inches = ViewGeometry.diagonalFor(1.5, 4f, 46f)
        assertEquals(1.5, ViewGeometry.sizeFactor(inches.toFloat(), 4f, 46f), 1e-6)
    }

    private fun map(m: FloatArray, u: Float, v: Float): Pair<Float, Float> {
        val w = m[6] * u + m[7] * v + m[8]
        return Pair((m[0] * u + m[1] * v + m[2]) / w, (m[3] * u + m[4] * v + m[5]) / w)
    }

    @Test
    fun aScreenTwiceAsLargeIsDrawnTwiceAsLargeAroundTheMiddle() {
        val identity = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
        val m = FloatArray(9)
        val depth = ScreenProjection.sceneToDisplay(identity, focal / 2, focal, 1920, 1080, 1920, 1080, m)
        assertEquals(1.0, depth, 1e-6)
        val centre = map(m, 960f, 540f)
        assertEquals(960f, centre.first, 0.01f)
        assertEquals(540f, centre.second, 0.01f)
        val right = map(m, 1060f, 590f)
        assertEquals(1160f, right.first, 0.01f)
        assertEquals(640f, right.second, 0.01f)
    }

    @Test
    fun theOldSignatureStillMeansPixelForPixel() {
        val identity = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
        val a = FloatArray(9)
        val b = FloatArray(9)
        ScreenProjection.sceneToDisplay(identity, focal, 1920, 1080, 1920, 1080, a)
        ScreenProjection.sceneToDisplay(identity, focal, focal, 1920, 1080, 1920, 1080, b)
        for (i in 0 until 9) assertEquals(a[i], b[i], 1e-4f)
    }

    @Test
    fun theHeadPointsAtTheSamePlaceOnALargerScreenWhenTurnedTheSame() {
        // Turned 5 degrees to the right: on a screen twice as large the point moves half as many
        // scene pixels, because each pixel spans twice the angle.
        val turned = ScreenProjection.turned(Math.toRadians(-5.0), 0.0, DoubleArray(9))
        val one = FloatArray(2)
        val two = FloatArray(2)
        assertTrue(ScreenProjection.gazePoint(turned, focal, 1920, 1080, 1.0, one))
        assertTrue(ScreenProjection.gazePoint(turned, focal / 2, 1920, 1080, 1.0, two))
        assertEquals((one[0] - 960f) / 2f, two[0] - 960f, 0.5f)
    }
}
