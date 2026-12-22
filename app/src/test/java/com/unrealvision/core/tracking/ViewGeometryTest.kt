package com.unrealvision.core.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewGeometryTest {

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
}
