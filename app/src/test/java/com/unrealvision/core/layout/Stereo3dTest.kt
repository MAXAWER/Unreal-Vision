package com.unrealvision.core.layout

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class Stereo3dTest {
    private fun rect(format: Video3d, eye: Int, swap: Boolean = false) = Stereo3d.sourceRect(format, eye, swap)

    @Test
    fun sideBySideGivesTheLeftHalfToTheLeftEye() {
        assertArrayEquals(floatArrayOf(0f, 0f, 0.5f, 1f), rect(Video3d.SBS_HALF, Stereo3d.LEFT), 0f)
        assertArrayEquals(floatArrayOf(0.5f, 0f, 1f, 1f), rect(Video3d.SBS_HALF, Stereo3d.RIGHT), 0f)
    }

    @Test
    fun swappingHandsTheHalvesTheOtherWayRound() {
        assertArrayEquals(floatArrayOf(0.5f, 0f, 1f, 1f), rect(Video3d.SBS_HALF, Stereo3d.LEFT, swap = true), 0f)
        assertArrayEquals(floatArrayOf(0f, 0.5f, 1f, 1f), rect(Video3d.TB_HALF, Stereo3d.LEFT, swap = true), 0f)
    }

    @Test
    fun fullResolutionFramesSkipTheBars() {
        assertArrayEquals(floatArrayOf(0f, 0.25f, 0.5f, 0.75f), rect(Video3d.SBS_FULL, Stereo3d.LEFT), 0f)
        assertArrayEquals(floatArrayOf(0.25f, 0.5f, 0.75f, 1f), rect(Video3d.TB_FULL, Stereo3d.RIGHT), 0f)
    }

    @Test
    fun offShowsTheWholeWindowToBothEyes() {
        assertArrayEquals(floatArrayOf(0f, 0f, 1f, 1f), rect(Video3d.OFF, Stereo3d.RIGHT), 0f)
    }
}
