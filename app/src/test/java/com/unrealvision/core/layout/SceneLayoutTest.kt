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
    fun eyeViewportsAreTheTwoHalves() {
        assertEquals(IRect(0, 0, 1920, 1080), SceneLayout.eyeViewport(sbs, Eye.LEFT))
        assertEquals(IRect(1920, 0, 3840, 1080), SceneLayout.eyeViewport(sbs, Eye.RIGHT))
    }

    @Test
    fun fullScaleWorkspaceIsTheViewport() {
        assertEquals(full, SceneLayout.workspace(full, 100))
        // With nothing freed up there is nowhere to shift to.
        assertEquals(full, SceneLayout.workspace(full, 100, 100, -100))
    }

    @Test
    fun scaledWorkspaceIsCentred() {
        assertEquals(IRect(480, 270, 1440, 810), SceneLayout.workspace(full, 50))
    }

    @Test
    fun offsetsReachButNeverCrossTheEdges() {
        assertEquals(IRect(960, 540, 1920, 1080), SceneLayout.workspace(full, 50, 100, 100))
        assertEquals(IRect(0, 0, 960, 540), SceneLayout.workspace(full, 50, -100, -100))
        assertEquals(IRect(960, 540, 1920, 1080), SceneLayout.workspace(full, 50, 500, 500))
    }

    @Test
    fun workspaceFollowsTheEyeViewport() {
        val right = SceneLayout.eyeViewport(sbs, Eye.RIGHT)
        assertEquals(IRect(2400, 270, 3360, 810), SceneLayout.workspace(right, 50))
    }

    @Test
    fun scaleIsLimitedToASaneRange() {
        assertEquals(SceneLayout.workspace(full, 25), SceneLayout.workspace(full, 1))
        assertEquals(full, SceneLayout.workspace(full, 400))
    }

    @Test
    fun fitAspectLetterboxesAndPillarboxes() {
        // 21:9 content in 16:9: bars above and below.
        assertEquals(IRect(0, 135, 1920, 945), SceneLayout.fitAspect(full, 2560, 1080))
        // Portrait content: bars left and right.
        assertEquals(IRect(656, 0, 1263, 1080), SceneLayout.fitAspect(full, 1080, 1920))
        // Same aspect at a higher resolution fills the container.
        assertEquals(full, SceneLayout.fitAspect(full, 2560, 1440))
    }

    @Test
    fun splitHonoursRatioAndGap() {
        val (left, right) = SceneLayout.split(full, 50, 8)

        assertEquals(IRect(0, 0, 956, 1080), left)
        assertEquals(IRect(964, 0, 1920, 1080), right)
        assertEquals(8, right.left - left.right)
    }

    @Test
    fun splitRatioIsClamped() {
        val (narrow, _) = SceneLayout.split(full, 5, 0)
        val (wide, _) = SceneLayout.split(full, 99, 0)

        assertEquals(384, narrow.width)
        assertEquals(1536, wide.width)
    }

    @Test
    fun dividerPositionMapsBackToARatio() {
        assertEquals(50, SceneLayout.splitRatioAt(full, 960))
        assertEquals(20, SceneLayout.splitRatioAt(full, 10))
        assertEquals(80, SceneLayout.splitRatioAt(full, 1900))
    }

    @Test
    fun anchoredWindowSitsInTheRequestedCorner() {
        val eye = SceneLayout.eyeViewport(sbs, Eye.RIGHT)

        assertEquals(IRect(3320, 180, 3800, 1040), SceneLayout.anchored(eye, 480, 860, Anchor.BOTTOM_RIGHT, 40))
        assertEquals(IRect(1960, 40, 2440, 900), SceneLayout.anchored(eye, 480, 860, Anchor.TOP_LEFT, 40))
        assertEquals(IRect(2640, 110, 3120, 970), SceneLayout.anchored(eye, 480, 860, Anchor.CENTER, 40))
    }

    @Test
    fun anchoredWindowNeverLeavesItsEye() {
        val eye = SceneLayout.eyeViewport(sbs, Eye.LEFT)
        val rect = SceneLayout.anchored(eye, 4000, 3000, Anchor.BOTTOM_RIGHT, 40)

        assertTrue(rect.left >= eye.left && rect.right <= eye.right)
        assertTrue(rect.top >= eye.top && rect.bottom <= eye.bottom)
        // Aspect ratio 4:3 survives the shrink.
        assertEquals(4f / 3f, rect.width.toFloat() / rect.height, 0.01f)
    }

    @Test
    fun cascadeStepsNewWindowsAndStaysInside() {
        val first = SceneLayout.cascade(full, 0, 1000, 640)
        val second = SceneLayout.cascade(full, 1, 1000, 640)

        assertEquals(IRect(460, 220, 1460, 860), first)
        assertEquals(48, second.left - first.left)
        assertEquals(48, second.top - first.top)
        for (index in 0 until 40) {
            val rect = SceneLayout.cascade(full, index, 1000, 640)
            assertTrue("window $index left the workspace: $rect", rect.right <= 1920 && rect.bottom <= 1080)
        }
    }

    @Test
    fun cascadeShrinksOversizedWindows() {
        assertEquals(full, SceneLayout.cascade(full, 3, 5000, 5000))
    }

    @Test
    fun moveKeepsAGrabbablePartVisible() {
        val rect = IRect(100, 100, 700, 500)

        assertEquals(IRect(150, 130, 750, 530), SceneLayout.move(rect, 50, 30, full))
        // Dragged far off to the right and bottom: a strip stays on screen.
        val far = SceneLayout.move(rect, 5000, 5000, full)
        assertEquals(1920 - 96, far.left)
        assertEquals(1080 - 96, far.top)
        // The title bar can never go above the top edge.
        assertEquals(0, SceneLayout.move(rect, 0, -5000, full).top)
        assertEquals(96, SceneLayout.move(rect, -5000, 0, full).right)
    }

    @Test
    fun resizeRespectsMinimumAndBounds() {
        val rect = IRect(100, 100, 700, 500)

        assertEquals(IRect(100, 100, 800, 560), SceneLayout.resize(rect, 100, 60, full))
        val tiny = SceneLayout.resize(rect, -5000, -5000, full)
        assertEquals(SceneLayout.MIN_WINDOW_EDGE, tiny.width)
        assertEquals(SceneLayout.MIN_WINDOW_EDGE, tiny.height)
        val huge = SceneLayout.resize(rect, 5000, 5000, full)
        assertEquals(1920, huge.right)
        assertEquals(1080, huge.bottom)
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
}
