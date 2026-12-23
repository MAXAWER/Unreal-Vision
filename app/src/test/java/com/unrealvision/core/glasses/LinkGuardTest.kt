package com.unrealvision.core.glasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkGuardTest {
    private val guard = LinkGuard()

    @Test
    fun `glasses that forget the mode with the picture are not switched for ever`() {
        var switches = 0
        for (round in 0 until 10) {
            val now = round * 15_000L
            guard.came(now)
            if (guard.mayAsk(GlassesDisplayMode.SBS_60, now)) {
                guard.ask(GlassesDisplayMode.SBS_60, now)
                switches++
                guard.lost(now + 1000)
            }
        }
        assertEquals(1, switches)
        assertFalse("a wanted switch is no fault", guard.unsteady)
        guard.wish()
        assertTrue(guard.mayAsk(GlassesDisplayMode.SBS_60, 160_000))
    }

    @Test
    fun `a picture that goes away twice soon after it came is unsteady`() {
        guard.came(0)
        guard.lost(1000)
        assertFalse(guard.unsteady)
        guard.came(5000)
        guard.lost(6000)
        assertTrue(guard.unsteady)
        guard.forgive()
        assertFalse(guard.unsteady)
    }

    @Test
    fun `unplugging after a while is not`() {
        for (i in 0 until 5) {
            guard.came(i * 60_000L)
            guard.lost(i * 60_000L + 30_000)
        }
        assertFalse(guard.unsteady)
    }

    @Test
    fun `nobody asked for another mode, so none is wanted`() {
        assertNull(GlassesDisplayMode.wanted(GlassesDisplayMode.MIRROR_60, sideBySide = false, refreshRate = 0))
        assertNull(GlassesDisplayMode.wanted(GlassesDisplayMode.MIRROR_120, sideBySide = false, refreshRate = 0))
        assertNull(GlassesDisplayMode.wanted(null, sideBySide = false, refreshRate = 0))
        assertEquals(GlassesDisplayMode.MIRROR_120, GlassesDisplayMode.wanted(GlassesDisplayMode.MIRROR_60, false, 120))
        assertEquals(GlassesDisplayMode.SBS_60, GlassesDisplayMode.wanted(GlassesDisplayMode.MIRROR_60, true, 0))
        assertNull(GlassesDisplayMode.wanted(GlassesDisplayMode.SBS_72, true, 0))
        assertEquals("left in 3D", GlassesDisplayMode.MIRROR_60, GlassesDisplayMode.wanted(GlassesDisplayMode.SBS_60, false, 0))
    }
}
