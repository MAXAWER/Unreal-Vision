package com.unrealvision.core.layout

import com.unrealvision.core.IRect
import com.unrealvision.core.Size
import com.unrealvision.core.display.ModeInfo
import com.unrealvision.core.display.ModePicker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneLayoutTest {
    private val hd = Size(1920, 1080)
    private val sbs = Size(3840, 1080)
    private val full = IRect(0, 0, 1920, 1080)

    @Test
    fun onlyStereoFramesCountAsSideBySide() {
        assertTrue(SceneLayout.isSideBySide(sbs))
        assertFalse(SceneLayout.isSideBySide(hd))
        assertFalse(SceneLayout.isSideBySide(Size(2560, 1080)))
        assertFalse(SceneLayout.isSideBySide(Size(3440, 1440)))
        assertFalse(SceneLayout.isSideBySide(Size(0, 0)))
    }

    @Test
    fun viewPointsMapOntoTheContentGrid() {
        // A 2560x1440 virtual display shown in a 1280x720 view.
        assertEquals(1280f, SceneLayout.toContentX(640f, 1280, 2560), 1e-3f)
        assertEquals(720f, SceneLayout.toContentY(360f, 720, 1440), 1e-3f)
        // Outside the view: clamped to the last pixel, never out of the display.
        assertEquals(2559f, SceneLayout.toContentX(5000f, 1280, 2560), 0f)
        assertEquals(0f, SceneLayout.toContentY(-20f, 720, 1440), 0f)
        assertEquals(0f, SceneLayout.toContentX(10f, 0, 2560), 0f)
    }
}

class ModePickerTest {
    private val modes = listOf(
        ModeInfo(1, 1920, 1080, 60.000004f),
        ModeInfo(2, 1920, 1080, 119.88f),
        ModeInfo(3, 1920, 1080, 90f),
        ModeInfo(4, 1280, 720, 144f),
    )

    @Test
    fun picksTheFastestNativeModeNotAboveTheRequest() {
        assertEquals(2, ModePicker.pick(modes, 120)!!.id)
        assertEquals(3, ModePicker.pick(modes, 90)!!.id)
        assertEquals(3, ModePicker.pick(modes, 100)!!.id)
        assertEquals(1, ModePicker.pick(modes, 60)!!.id)
    }

    @Test
    fun neverTradesResolutionForSpeed() {
        assertEquals(2, ModePicker.pick(modes, 240)!!.id)
    }

    @Test
    fun fallsBackToTheSlowestModeWhenAllAreFaster() {
        assertEquals(1, ModePicker.pick(modes, 30)!!.id)
    }

    @Test
    fun emptyListYieldsNothing() {
        assertNull(ModePicker.pick(emptyList(), 120))
        assertEquals(emptyList<Int>(), ModePicker.refreshRates(emptyList()))
    }

    @Test
    fun matchesToleratesFractionalRates() {
        assertTrue(ModePicker.matches(modes[1], 120))
        assertFalse(ModePicker.matches(modes[2], 120))
    }

    @Test
    fun refreshRatesAreRoundedAndLimitedToNativeResolution() {
        assertEquals(listOf(60, 90, 120), ModePicker.refreshRates(modes))
    }

    @Test
    fun `the phone keeps pace with the glasses`() {
        val phone = listOf(60f, 90f, 120.00001f, 144f, 165f).mapIndexed { id, rate -> ModeInfo(id, 1080, 2400, rate) }
        fun pace(hz: Float) = ModePicker.pace(phone, hz)!!.refreshRate
        assertEquals("exactly as the phone itself names it", 120.00001f, pace(119.88f), 0f)
        assertEquals(60f, pace(60.000004f), 0f)
        assertEquals("rather a little fast than too slow", 90f, pace(72f), 0f)
        assertEquals("the best there is", 60f, ModePicker.pace(phone.take(1), 120f)!!.refreshRate, 0f)
        assertNull(ModePicker.pace(emptyList(), 120f))
    }
}
