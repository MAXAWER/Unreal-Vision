package com.unrealvision.core.input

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
    fun `losing the head ends the tilt once`() {
        tilt.update(25f, false, 1000)
        tilt.update(25f, false, 1500)
        assertTrue(tilt.reset())
        assertFalse(tilt.reset())
    }
}
