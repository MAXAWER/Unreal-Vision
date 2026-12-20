package com.unrealvision.vr

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class VrFormatTest {

    @Test
    fun namesTagTheUsualLayouts() {
        assertEquals(VrFormat(VrProjection.SPHERE_180, VrStereo.SIDE_BY_SIDE), VrFormat.guess("Canyon_VR180_LR.mp4", 5760, 2880))
        assertEquals(VrFormat(VrProjection.SPHERE_360, VrStereo.TOP_BOTTOM), VrFormat.guess("concert_360_TB.mp4", 3840, 3840))
        assertEquals(VrFormat(VrProjection.SPHERE_360, VrStereo.MONO), VrFormat.guess("city 360.mp4", 3840, 1920))
        assertEquals(VrFormat(VrProjection.FLAT, VrStereo.SIDE_BY_SIDE), VrFormat.guess("Avatar.2009.3D.HSBS.mkv", 1920, 1080))
        assertEquals(VrFormat(VrProjection.FLAT, VrStereo.SIDE_BY_SIDE, fullFrame = true), VrFormat.guess("Film.FSBS.mkv", 3840, 1080))
        assertEquals(VrFormat(VrProjection.FLAT, VrStereo.TOP_BOTTOM), VrFormat.guess("film-ou.mp4", 1920, 1080))
    }

    @Test
    fun withoutTagsTheFrameShapeDecides() {
        assertEquals(VrFormat(VrProjection.SPHERE_360, VrStereo.MONO), VrFormat.guess("VID_0001.mp4", 5760, 2880))
        assertEquals(VrFormat(VrProjection.FLAT, VrStereo.SIDE_BY_SIDE, fullFrame = true), VrFormat.guess("clip.mp4", 3840, 1080))
        assertEquals(VrFormat.FLAT_2D, VrFormat.guess("holiday.mp4", 1920, 1080))
        assertEquals(VrFormat.FLAT_2D, VrFormat.guess("", 0, 0))
    }

    @Test
    fun eachEyeGetsItsHalf() {
        val sbs = VrFormat(VrProjection.SPHERE_180, VrStereo.SIDE_BY_SIDE)
        assertArrayEquals(floatArrayOf(0f, 0f, 0.5f, 1f), sbs.eyeRect(0), 0f)
        assertArrayEquals(floatArrayOf(0.5f, 0f, 1f, 1f), sbs.eyeRect(1), 0f)
        val tb = VrFormat(VrProjection.SPHERE_360, VrStereo.TOP_BOTTOM)
        assertArrayEquals(floatArrayOf(0f, 0f, 1f, 0.5f), tb.eyeRect(0), 0f)
        assertArrayEquals(floatArrayOf(0f, 0.5f, 1f, 1f), tb.eyeRect(1), 0f)
        assertArrayEquals(floatArrayOf(0f, 0f, 1f, 1f), VrFormat.FLAT_2D.eyeRect(1), 0f)
    }

    @Test
    fun aFullSideBySideFilmKeepsEachEyesAspect() {
        assertEquals(16f / 9f, VrFormat(VrProjection.FLAT, VrStereo.SIDE_BY_SIDE, true).eyeAspect(3840, 1080), 1e-4f)
        assertEquals(16f / 9f, VrFormat(VrProjection.FLAT, VrStereo.SIDE_BY_SIDE).eyeAspect(1920, 1080), 1e-4f)
        assertEquals(16f / 9f, VrFormat(VrProjection.FLAT, VrStereo.TOP_BOTTOM, true).eyeAspect(1920, 2160), 1e-4f)
    }
}
