package com.unrealvision.core.input

import com.unrealvision.core.tracking.Quat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadTiltTest {
    private val tilt = HeadTilt()

    @Test
    fun `an ear held to either shoulder counts after a moment, until the head is upright`() {
        assertEquals(0, tilt.update(25f, false, 1000))
        assertEquals(0, tilt.update(25f, false, 1300))
        assertEquals(1, tilt.update(-25f, false, 1500))
        assertEquals(0, tilt.update(15f, false, 1600))
        assertEquals(-1, tilt.update(5f, false, 1700))
    }

    @Test
    fun `a head that is looking around is not tilted`() {
        tilt.update(25f, false, 1000)
        tilt.update(25f, true, 1200)
        assertEquals(0, tilt.update(25f, false, 1500))
    }

    @Test
    fun `only leaning to a shoulder is a tilt, not nodding or turning`() {
        fun turned(x: Double, y: Double, z: Double) =
            Quat().setRotationVector(Math.toRadians(x), Math.toRadians(y), Math.toRadians(z))

        assertEquals(30f, HeadTilt.of(turned(0.0, 0.0, 30.0)), 0.01f)
        assertEquals(-30f, HeadTilt.of(turned(0.0, 0.0, -30.0)), 0.01f)
        assertEquals(0f, HeadTilt.of(turned(-40.0, 0.0, 0.0)), 0.01f)
        assertEquals(0f, HeadTilt.of(turned(0.0, 70.0, 0.0)), 0.01f)
        val leaning = Quat().setProduct(turned(0.0, 70.0, 0.0), turned(0.0, 0.0, 25.0))
        assertEquals("whichever way the head faces", 25f, HeadTilt.of(leaning), 0.01f)
    }

    @Test
    fun `losing the head ends the tilt once`() {
        tilt.update(25f, false, 1000)
        tilt.update(25f, false, 1500)
        assertTrue(tilt.reset())
        assertFalse(tilt.reset())
    }
}
