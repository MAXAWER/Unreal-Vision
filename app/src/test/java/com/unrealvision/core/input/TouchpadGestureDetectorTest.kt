package com.unrealvision.core.input

import com.unrealvision.core.input.TouchpadGestureDetector.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchpadGestureDetectorTest {

    private class Recorder : TouchpadGestureDetector.Listener {
        val events = ArrayList<String>()
        var cursorX = 0f
        var cursorY = 0f
        var scrollX = 0f
        var scrollY = 0f
        var lastSpan = 0f

        override fun onCursorMove(dx: Float, dy: Float, dtMs: Float) {
            cursorX += dx
            cursorY += dy
            if (events.lastOrNull() != "move") events += "move"
        }

        override fun onTap() { events += "tap" }
        override fun onPressStart() { events += "press" }
        override fun onPressEnd() { events += "release" }
        override fun onScrollStart() { events += "scrollStart" }

        override fun onScroll(dx: Float, dy: Float) {
            scrollX += dx
            scrollY += dy
        }

        override fun onScrollEnd() { events += "scrollEnd" }

        override fun onPinchStart(span: Float) {
            lastSpan = span
            events += "pinchStart"
        }

        override fun onPinch(span: Float, dx: Float, dy: Float) { lastSpan = span }
        override fun onPinchEnd() { events += "pinchEnd" }
        override fun onTwoFingerTap() { events += "twoFingerTap" }
        override fun onThreeFingerTap() { events += "threeFingerTap" }
        override fun onThreeFingerHold() { events += "threeFingerHold" }
        override fun onEdgeBack() { events += "edgeBack" }
        override fun onSwipeHome() { events += "home" }
        override fun onAppSwitcher() { events += "switcher" }
        override fun onThreeFingerSwipe(direction: Int) { events += "swipe$direction" }
    }

    private val recorder = Recorder()
    private val detector = TouchpadGestureDetector(recorder)

    private fun touch(time: Long, action: Action, vararg points: Pair<Float, Float>, index: Int = 0) {
        val xs = FloatArray(points.size) { points[it].first }
        val ys = FloatArray(points.size) { points[it].second }
        detector.onTouch(time, action, index, points.size, xs, ys)
    }

    private val a = 100f to 100f
    private val b = 300f to 100f
    private val c = 500f to 100f

    @Test
    fun quickTouchIsATap() {
        touch(0, Action.DOWN, a)
        touch(80, Action.UP, a)

        assertEquals(listOf("tap"), recorder.events)
    }

    @Test
    fun jitterInsideTheSlopStillTapsAndDoesNotMoveTheCursor() {
        touch(0, Action.DOWN, a)
        touch(20, Action.MOVE, 104f to 103f)
        touch(60, Action.UP, 104f to 103f)

        assertEquals(listOf("tap"), recorder.events)
        assertEquals(0f, recorder.cursorX, 0f)
    }

    @Test
    fun draggingMovesTheCursorWithoutAJumpOrATap() {
        touch(0, Action.DOWN, a)
        touch(10, Action.MOVE, 120f to 100f) // crosses the slop: becomes the new origin
        touch(20, Action.MOVE, 150f to 110f)
        touch(30, Action.MOVE, 180f to 140f)
        touch(40, Action.UP, 180f to 140f)

        assertEquals(listOf("move"), recorder.events)
        assertEquals(60f, recorder.cursorX, 1e-3f)
        assertEquals(40f, recorder.cursorY, 1e-3f)
    }

    @Test
    fun restingFingerPressesAndLiftingReleases() {
        touch(0, Action.DOWN, a)
        assertTrue(detector.needsTicks)
        detector.onTime(200)
        assertEquals(emptyList<String>(), recorder.events)
        detector.onTime(330)
        assertTrue(detector.isHolding)
        touch(400, Action.MOVE, 160f to 100f)
        touch(450, Action.UP, 160f to 100f)

        assertEquals(listOf("press", "move", "release"), recorder.events)
        assertEquals(60f, recorder.cursorX, 1e-3f)
        assertFalse(detector.isHolding)
    }

    @Test
    fun holdFiresFromTheNextTouchSampleEvenWithoutATick() {
        touch(0, Action.DOWN, a)
        touch(500, Action.UP, a)

        assertEquals(listOf("press", "release"), recorder.events)
    }

    @Test
    fun twoFingersMovingTogetherScroll() {
        touch(0, Action.DOWN, a)
        touch(10, Action.POINTER_DOWN, a, b, index = 1)
        touch(20, Action.MOVE, 100f to 130f, 300f to 130f)
        touch(30, Action.MOVE, 100f to 180f, 300f to 180f)
        touch(40, Action.POINTER_UP, 100f to 180f, 300f to 180f, index = 1)
        touch(50, Action.MOVE, 100f to 400f) // the remaining finger must not move the cursor
        touch(60, Action.UP, 100f to 400f)

        assertEquals(listOf("scrollStart", "scrollEnd"), recorder.events)
        assertEquals(0f, recorder.scrollX, 1e-3f)
        assertEquals(50f, recorder.scrollY, 1e-3f)
        assertEquals(0f, recorder.cursorY, 0f)
    }

    @Test
    fun twoFingersSpreadingPinch() {
        touch(0, Action.DOWN, a)
        touch(10, Action.POINTER_DOWN, a, b, index = 1)
        touch(20, Action.MOVE, 60f to 100f, 340f to 100f)
        touch(30, Action.MOVE, 20f to 100f, 380f to 100f)
        touch(40, Action.POINTER_UP, 20f to 100f, 380f to 100f, index = 0)
        touch(50, Action.UP, 380f to 100f)

        assertEquals(listOf("pinchStart", "pinchEnd"), recorder.events)
        assertEquals(360f, recorder.lastSpan, 1e-3f)
    }

    @Test
    fun pinchCanBeDisabled() {
        detector.config.pinchEnabled = false
        touch(0, Action.DOWN, a)
        touch(10, Action.POINTER_DOWN, a, b, index = 1)
        touch(20, Action.MOVE, 20f to 100f, 380f to 100f)
        touch(30, Action.UP, 380f to 100f)

        assertFalse(recorder.events.contains("pinchStart"))
    }

    @Test
    fun twoFingerTapIsReportedOnce() {
        touch(0, Action.DOWN, a)
        touch(15, Action.POINTER_DOWN, a, b, index = 1)
        touch(90, Action.POINTER_UP, a, b, index = 1)
        touch(110, Action.UP, a)

        assertEquals(listOf("twoFingerTap"), recorder.events)
    }

    @Test
    fun slowTwoFingerTouchIsNotATap() {
        touch(0, Action.DOWN, a)
        touch(15, Action.POINTER_DOWN, a, b, index = 1)
        touch(900, Action.POINTER_UP, a, b, index = 1)
        touch(910, Action.UP, a)

        assertEquals(emptyList<String>(), recorder.events)
    }

    @Test
    fun threeFingerTap() {
        touch(0, Action.DOWN, a)
        touch(10, Action.POINTER_DOWN, a, b, index = 1)
        touch(20, Action.POINTER_DOWN, a, b, c, index = 2)
        touch(100, Action.POINTER_UP, a, b, c, index = 2)
        touch(110, Action.POINTER_UP, a, b, index = 1)
        touch(120, Action.UP, a)

        assertEquals(listOf("threeFingerTap"), recorder.events)
    }

    @Test
    fun twoFingerTapWithTheFirstFingerLeavingFirst() {
        touch(0, Action.DOWN, a)
        touch(15, Action.POINTER_DOWN, a, b, index = 1)
        touch(90, Action.POINTER_UP, a, b, index = 0)
        touch(110, Action.UP, b)

        assertEquals(listOf("twoFingerTap"), recorder.events)
    }

    @Test
    fun aFingerBrushingThePadDoesNotFreezeTheCursorOrGoBack() {
        touch(0, Action.DOWN, a)
        touch(10, Action.MOVE, 130f to 100f)
        touch(20, Action.MOVE, 160f to 100f)
        touch(30, Action.POINTER_DOWN, 160f to 100f, 360f to 100f, index = 1)
        touch(60, Action.POINTER_UP, 160f to 100f, 360f to 100f, index = 1)
        touch(70, Action.MOVE, 200f to 100f)
        touch(80, Action.MOVE, 230f to 100f)
        touch(90, Action.UP, 230f to 100f)

        assertEquals(listOf("move"), recorder.events)
        assertEquals(60f, recorder.cursorX, 1e-3f)
    }

    @Test
    fun threeFingerTouchWithOneFingerLeftRestingIsNoHold() {
        touch(0, Action.DOWN, a)
        touch(10, Action.POINTER_DOWN, a, b, index = 1)
        touch(20, Action.POINTER_DOWN, a, b, c, index = 2)
        touch(100, Action.POINTER_UP, a, b, c, index = 2)
        touch(110, Action.POINTER_UP, a, b, index = 1)
        detector.onTime(800)
        detector.onTime(1000)
        touch(1100, Action.UP, a)

        assertEquals(emptyList<String>(), recorder.events)
    }

    @Test
    fun threeFingerHoldFiresOnceAndSuppressesTheTap() {
        touch(0, Action.DOWN, a)
        touch(10, Action.POINTER_DOWN, a, b, index = 1)
        touch(20, Action.POINTER_DOWN, a, b, c, index = 2)
        detector.onTime(500)
        detector.onTime(730)
        detector.onTime(900)
        touch(1000, Action.UP, a)

        assertEquals(listOf("threeFingerHold"), recorder.events)
    }

    @Test
    fun aSecondFingerWhileMovingSwitchesToScrolling() {
        touch(0, Action.DOWN, a)
        touch(10, Action.MOVE, 130f to 100f)
        touch(20, Action.MOVE, 160f to 100f)
        touch(30, Action.POINTER_DOWN, 160f to 100f, 360f to 100f, index = 1)
        touch(40, Action.MOVE, 160f to 160f, 360f to 160f)
        touch(50, Action.MOVE, 160f to 200f, 360f to 200f)
        touch(60, Action.UP, 160f to 200f)

        assertEquals(listOf("move", "scrollStart", "scrollEnd"), recorder.events)
        assertEquals(40f, recorder.scrollY, 1e-3f)
    }

    @Test
    fun tapDragHoldsBackTheClickAndStartsADrag() {
        detector.config.tapDrag = true
        touch(0, Action.DOWN, a)
        touch(60, Action.UP, a)
        assertEquals(emptyList<String>(), recorder.events)
        touch(140, Action.DOWN, a)
        touch(160, Action.MOVE, 140f to 100f)
        touch(180, Action.MOVE, 200f to 100f)
        touch(220, Action.UP, 200f to 100f)

        assertEquals(listOf("press", "move", "release"), recorder.events)
        assertEquals(60f, recorder.cursorX, 1e-3f)
    }

    @Test
    fun tapDragStillDeliversASingleTapAfterTheWindow() {
        detector.config.tapDrag = true
        touch(0, Action.DOWN, a)
        touch(60, Action.UP, a)
        assertTrue(detector.needsTicks)
        detector.onTime(200)
        assertEquals(emptyList<String>(), recorder.events)
        detector.onTime(270)

        assertEquals(listOf("tap"), recorder.events)
        assertFalse(detector.needsTicks)
    }

    @Test
    fun tapDragTurnsTwoQuickTapsIntoADoubleClick() {
        detector.config.tapDrag = true
        touch(0, Action.DOWN, a)
        touch(50, Action.UP, a)
        touch(120, Action.DOWN, a)
        touch(170, Action.UP, a)

        assertEquals(listOf("tap", "tap"), recorder.events)
    }

    @Test
    fun airMouseModeScrollsWithOneFingerAndTapsStillClick() {
        detector.config.oneFingerScrolls = true
        touch(0, Action.DOWN, a)
        touch(10, Action.MOVE, 100f to 130f)
        touch(20, Action.MOVE, 100f to 190f)
        touch(30, Action.UP, 100f to 190f)
        touch(500, Action.DOWN, a)
        touch(560, Action.UP, a)

        assertEquals(listOf("scrollStart", "scrollEnd", "tap"), recorder.events)
        assertEquals(60f, recorder.scrollY, 1e-3f)
        assertEquals(0f, recorder.cursorY, 0f)
    }

    @Test
    fun airMouseHoldIgnoresFingerTravel() {
        detector.config.oneFingerScrolls = true
        touch(0, Action.DOWN, a)
        detector.onTime(400)
        touch(450, Action.MOVE, 180f to 100f)
        touch(500, Action.UP, 180f to 100f)

        assertEquals(listOf("press", "release"), recorder.events)
        assertEquals(0f, recorder.cursorX, 0f)
    }

    @Test
    fun cancelReleasesAnActivePress() {
        touch(0, Action.DOWN, a)
        detector.onTime(400)
        touch(410, Action.CANCEL, a)

        assertEquals(listOf("press", "release"), recorder.events)
        assertFalse(detector.needsTicks)
    }

    @Test
    fun cancelEndsAnActiveScroll() {
        touch(0, Action.DOWN, a)
        touch(10, Action.POINTER_DOWN, a, b, index = 1)
        touch(20, Action.MOVE, 100f to 160f, 300f to 160f)
        detector.cancel()

        assertEquals(listOf("scrollStart", "scrollEnd"), recorder.events)
    }

    @Test
    fun liftingTheFirstFingerDuringAHoldContinuesFromTheOther() {
        touch(0, Action.DOWN, a)
        detector.onTime(400)
        touch(410, Action.POINTER_DOWN, a, b, index = 1)
        touch(420, Action.POINTER_UP, a, b, index = 0)
        touch(430, Action.MOVE, 310f to 100f)
        touch(440, Action.UP, 310f to 100f)

        assertEquals(listOf("press", "move", "release"), recorder.events)
        assertEquals(10f, recorder.cursorX, 1e-3f)
    }

    // ------------------------------------------------------------ edge swipes

    private fun pad() {
        detector.config.padWidth = 400f
        detector.config.padHeight = 600f
        detector.config.edgeZone = 28f
    }

    @Test
    fun swipeInFromTheLeftEdgeGoesBack() {
        pad()
        touch(0, Action.DOWN, 5f to 300f)
        touch(20, Action.MOVE, 30f to 302f)
        touch(40, Action.MOVE, 90f to 305f)
        touch(60, Action.UP, 90f to 305f)
        assertEquals(listOf("edgeBack"), recorder.events)
        assertEquals(0f, recorder.cursorX)
    }

    @Test
    fun swipeInFromTheRightEdgeGoesBack() {
        pad()
        touch(0, Action.DOWN, 396f to 300f)
        touch(20, Action.MOVE, 350f to 300f)
        touch(40, Action.MOVE, 300f to 300f)
        touch(60, Action.UP, 300f to 300f)
        assertEquals(listOf("edgeBack"), recorder.events)
    }

    @Test
    fun tooShortAnEdgeSwipeDoesNothing() {
        pad()
        touch(0, Action.DOWN, 5f to 300f)
        touch(20, Action.MOVE, 30f to 300f)
        touch(40, Action.UP, 30f to 300f)
        assertEquals(emptyList<String>(), recorder.events)
    }

    @Test
    fun movingAlongTheEdgeStillMovesTheCursor() {
        pad()
        touch(0, Action.DOWN, 5f to 300f)
        touch(20, Action.MOVE, 6f to 250f)
        touch(40, Action.MOVE, 7f to 200f)
        touch(60, Action.UP, 7f to 200f)
        assertEquals(listOf("move"), recorder.events)
    }

    @Test
    fun swipeUpFromTheBottomGoesHome() {
        pad()
        touch(0, Action.DOWN, 200f to 595f)
        touch(20, Action.MOVE, 200f to 560f)
        touch(40, Action.MOVE, 200f to 480f)
        touch(60, Action.UP, 200f to 480f)
        assertEquals(listOf("home"), recorder.events)
    }

    @Test
    fun swipeUpAndHoldOpensTheSwitcher() {
        pad()
        touch(0, Action.DOWN, 200f to 595f)
        touch(20, Action.MOVE, 200f to 560f)
        touch(40, Action.MOVE, 200f to 480f)
        detector.onTime(500)
        touch(520, Action.UP, 200f to 480f)
        assertEquals(listOf("switcher"), recorder.events)
    }

    @Test
    fun threeFingersSwipedSidewaysSwitchApps() {
        pad()
        touch(0, Action.DOWN, 100f to 300f)
        touch(5, Action.POINTER_DOWN, 100f to 300f, 150f to 300f, index = 1)
        touch(10, Action.POINTER_DOWN, 100f to 300f, 150f to 300f, 200f to 300f, index = 2)
        touch(30, Action.MOVE, 160f to 300f, 210f to 300f, 260f to 300f)
        touch(50, Action.MOVE, 220f to 305f, 270f to 305f, 320f to 305f)
        touch(60, Action.POINTER_UP, 220f to 305f, 270f to 305f, 320f to 305f, index = 2)
        touch(62, Action.POINTER_UP, 220f to 305f, 270f to 305f, index = 1)
        touch(64, Action.UP, 220f to 305f)
        assertEquals(listOf("swipe1"), recorder.events)
    }

    @Test fun cancelAtDeadlineDoesNotFireAnAction() {
        touch(0, Action.DOWN, a)
        touch(450, Action.CANCEL, a)
        touch(500, Action.DOWN, a)
        touch(510, Action.POINTER_DOWN, a, b, index = 1)
        touch(520, Action.POINTER_DOWN, a, b, c, index = 2)
        touch(1300, Action.CANCEL, a, b, c)
        assertTrue(recorder.events.isEmpty())
        assertFalse(detector.needsTicks)
    }

    @Test fun twoFingerBackStillWorksAfterScreenToggle() {
        touch(0, Action.DOWN, a)
        touch(5, Action.POINTER_DOWN, a, b, index = 1)
        touch(10, Action.POINTER_DOWN, a, b, c, index = 2)
        detector.onTime(800)
        touch(810, Action.POINTER_UP, a, b, c, index = 2)
        touch(820, Action.POINTER_UP, a, b, index = 1)
        touch(830, Action.UP, a)
        touch(900, Action.DOWN, a)
        touch(905, Action.POINTER_DOWN, a, b, index = 1)
        touch(950, Action.POINTER_UP, a, b, index = 1)
        touch(960, Action.UP, a)
        assertEquals(listOf("threeFingerHold", "twoFingerTap"), recorder.events)
    }
}
