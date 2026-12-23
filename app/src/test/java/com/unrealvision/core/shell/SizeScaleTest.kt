package com.unrealvision.core.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SizeScaleTest {
    private val scale = SizeScale(0.5f, 2f)

    @Test
    fun `the ends are the ends and the middle is as far from either`() {
        assertEquals(0.5f, scale.factor(0f), 1e-4f)
        assertEquals(2f, scale.factor(1f), 1e-4f)
        assertEquals(0.5f, scale.place(1f), 1e-4f)
        assertEquals(1f, scale.place(9f), 0f)
    }

    @Test
    fun `it settles on a size with a name and stays there`() {
        for (step in SizeStep.entries) {
            assertEquals(step.factor, scale.factor(scale.place(step.factor * 1.03f)), 0f)
            assertEquals(step.factor, scale.factor(scale.place(step.factor * 0.97f)), 0f)
            assertEquals(step, SizeStep.of(scale.factor(scale.place(step.factor))))
        }
    }

    @Test
    fun `between two of them every size can be had`() {
        assertEquals(1.12f, scale.factor(scale.place(1.12f)), 1e-3f)
        assertNull(SizeStep.of(1.12f))
    }
}
