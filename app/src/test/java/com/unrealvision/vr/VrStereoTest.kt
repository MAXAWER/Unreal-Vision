package com.unrealvision.vr

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VrStereoTest {
    @Test
    fun `only a film with two pictures needs the glasses in 3D`() {
        assertFalse(VrFormat.guess("IMG_2024.mp4", 1920, 1080).isStereo)
        assertFalse(VrFormat.guess("", 0, 0).isStereo)
        assertTrue(VrFormat(VrProjection.FLAT, VrStereo.SIDE_BY_SIDE).isStereo)
    }
}
