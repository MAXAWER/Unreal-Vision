package com.unrealvision.core.layout

import com.unrealvision.core.Size
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaceFrameTest {
    private fun layout() = SpaceLayout(listOf(SpacePlane(1, Size(100, 50), 0.0, 0.0)), 1000.0, Size(1920, 1080), 0.0)

    private val frame = SpaceFrame().also {
        it.layout = layout()
        it.changed()
    }

    @Test
    fun `a picture that stays as it is has not changed`() {
        assertFalse(frame.changed())
        assertFalse(frame.changed())
    }

    @Test
    fun `whatever moves, fades or is laid out anew is told once`() {
        val changes = listOf<() -> Unit>(
            { frame.middle[0][2] += 0.01f }, { frame.alpha[0] = 0.5f }, { frame.layout = layout() }, { frame.stereo = true },
            { frame.right[0][8] = 2f }, { frame.stereo = false },
        )
        for (change in changes) {
            change()
            assertTrue(frame.changed())
            assertFalse(frame.changed())
        }
    }

    @Test
    fun `planes and eyes that are not shown do not count`() {
        frame.middle[1][0] = 3f
        frame.left[0][0] = 3f
        assertFalse(frame.changed())
    }
}
