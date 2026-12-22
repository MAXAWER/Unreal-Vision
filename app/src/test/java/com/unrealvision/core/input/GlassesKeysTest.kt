package com.unrealvision.core.input

import com.unrealvision.core.input.GlassesKeys.Meaning
import org.junit.Assert.assertEquals
import org.junit.Test

class GlassesKeysTest {
    private val keys = GlassesKeys()

    @Test
    fun `up clicks and down goes back`() {
        assertEquals(Meaning.CLICK, keys.onPress(up = true, nowMs = 1000))
        assertEquals(Meaning.BACK, keys.onPress(up = false, nowMs = 3000))
    }

    @Test
    fun `down straight after up centres, once`() {
        keys.onPress(up = true, nowMs = 1000)
        assertEquals(Meaning.CENTRE, keys.onPress(up = false, nowMs = 1300))
        assertEquals(Meaning.BACK, keys.onPress(up = false, nowMs = 1350))
    }
}
