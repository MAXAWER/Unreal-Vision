package com.unrealvision.core.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeKeysTest {
    private val seen = Recorder()
    private var resting = false
    private var waiting = false
    private var dropped = 0
    private val keys = VolumeKeys(seen, object : VolumeKeys.Host {
        override fun wakePointer() = resting.also { resting = false }

        override fun dropPress() {
            dropped++
        }

        override fun haptic(strong: Boolean) {}

        override fun waitForHold() {
            waiting = true
        }

        override fun cancelWait() {
            waiting = false
        }
    })

    private fun press(up: Boolean, wanted: Boolean = true) = keys.onKey(up, down = true, repeat = false, wanted = wanted)

    private fun release(up: Boolean, wanted: Boolean = true) = keys.onKey(up, down = false, repeat = false, wanted = wanted)

    @Test
    fun `volume up is the button of the pointer`() {
        assertTrue(press(up = true))
        assertTrue(release(up = true))
        assertEquals(listOf("press PRIMARY", "release PRIMARY"), seen.take())
    }

    @Test
    fun `volume down goes back, or home when held`() {
        press(up = false)
        assertTrue(waiting)
        release(up = false)
        assertEquals(listOf("BACK 0"), seen.take())

        press(up = false)
        keys.held()
        release(up = false)
        assertEquals(listOf("HOME 0"), seen.take())
    }

    @Test
    fun `both together centre and do nothing else, in either order`() {
        press(up = true)
        press(up = false)
        release(up = true)
        release(up = false)
        assertEquals(listOf("press PRIMARY", "RECENTER 0"), seen.take())
        assertEquals(1, dropped)

        press(up = false)
        press(up = true)
        release(up = false)
        release(up = true)
        assertEquals(listOf("RECENTER 0"), seen.take())
        assertFalse(waiting)
    }

    @Test
    fun `a resting pointer is only woken`() {
        resting = true
        press(up = true)
        release(up = true)
        assertEquals(emptyList<String>(), seen.take())
    }

    @Test
    fun `a key goes the way its press went`() {
        assertFalse(press(up = true, wanted = false))
        assertFalse(release(up = true, wanted = true))
        assertTrue(press(up = true, wanted = true))
        assertTrue(release(up = true, wanted = false))
    }

    @Test
    fun `nothing stays held when the keys are gone`() {
        press(up = true)
        seen.take()
        keys.release()
        assertEquals(listOf("release PRIMARY"), seen.take())
        assertFalse(release(up = true))
    }
}
