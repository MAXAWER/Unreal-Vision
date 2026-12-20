package com.unrealvision.input

import com.unrealvision.core.IRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DockTest {
    private val area = IRect(0, 0, 1920, 1080)

    /** At density 2 a button is 100 px, the strip 8 px, and the frame begins at x = 8. */
    private val dock = Dock().apply {
        layout(area, 2f)
        shown = true
    }

    private fun button(action: DockAction): IRect = dock.buttons.first { it.action == action }.bounds

    @Test
    fun allButtonsAreLaidOutInAColumnAtTheLeftEdge() {
        assertEquals(DockAction.entries, dock.buttons.map { it.action })
        assertEquals(100, dock.buttonSize)
        var previous: IRect? = null
        for (item in dock.buttons) {
            assertEquals(16, item.bounds.left)
            assertEquals(100, item.bounds.width)
            assertEquals(100, item.bounds.height)
            previous?.let { assertEquals(it.bottom + 12, item.bounds.top) }
            previous = item.bounds
        }
        // Centred vertically.
        assertEquals(1080 - dock.buttons.last().bounds.bottom, dock.buttons.first().bounds.top)
        assertEquals(IRect(0, dock.handle.top, 8, dock.handle.bottom), dock.handle)
    }

    @Test
    fun theButtonsShrinkToFitALowArea() {
        dock.layout(IRect(0, 0, 1920, 400), 2f)
        assertTrue(dock.buttonSize < 100)
        assertTrue(dock.buttons.first().bounds.top >= 0)
        assertTrue(dock.buttons.last().bounds.bottom <= 400)
    }

    @Test
    fun closedItOpensOnlyAtTheStrip() {
        // Where the buttons will be is not the dock yet.
        assertFalse(dock.track(60f, 540f, true))
        assertFalse(dock.expanded)
        assertFalse(dock.track(8f, 540f, true))
        assertFalse(dock.expanded)
        assertTrue(dock.track(7f, 540f, true))
        assertTrue(dock.expanded)
    }

    @Test
    fun theStripOpensItOnlyAlongTheDock() {
        dock.track(0f, 20f, true)
        assertFalse(dock.expanded)
        dock.track(0f, 1070f, true)
        assertFalse(dock.expanded)
    }

    @Test
    fun closedItTakesNoPresses() {
        dock.track(60f, 540f, true)
        assertNull(dock.buttonAt(60f, 540f))
        assertFalse(dock.covers(60f, 540f))
    }

    @Test
    fun onceOpenItStaysOpenOverAWiderZone() {
        dock.track(0f, 540f, true)
        val back = button(DockAction.BACK)
        assertTrue(dock.track(back.centerX.toFloat(), back.centerY.toFloat(), true))
        assertTrue(dock.expanded)
        assertEquals(DockAction.BACK, dock.hover)
        assertEquals(DockAction.BACK, dock.buttonAt(back.centerX.toFloat(), back.centerY.toFloat()))
        // A little beside the buttons it is still open, but nothing is under the cursor.
        assertTrue(dock.track(dock.frame.right + 50f, 540f, true))
        assertTrue(dock.expanded)
        assertNull(dock.hover)
        assertFalse(dock.covers(dock.frame.right + 50f, 540f))
        // Further away it closes, and is not opened again by coming back halfway.
        assertTrue(dock.track(600f, 540f, true))
        assertFalse(dock.expanded)
        dock.track(60f, 540f, true)
        assertFalse(dock.expanded)
    }

    @Test
    fun theOpenDockLeavesTheStripToWhatIsBehindIt() {
        dock.track(0f, 540f, true)
        assertTrue(dock.expanded)
        assertFalse(dock.covers(3f, 540f))
        assertNull(dock.buttonAt(3f, 540f))
        // Between two buttons a press is the dock's, though it hits none.
        val gapY = button(DockAction.BACK).bottom + 5f
        assertTrue(dock.covers(60f, gapY))
        assertNull(dock.buttonAt(60f, gapY))
    }

    @Test
    fun aHiddenCursorClosesIt() {
        dock.track(0f, 540f, true)
        assertTrue(dock.track(0f, 540f, false))
        assertFalse(dock.expanded)
    }

    @Test
    fun aDockThatIsNotShownNeverOpens() {
        dock.shown = false
        dock.track(0f, 540f, true)
        assertFalse(dock.expanded)
        assertNull(dock.buttonAt(60f, 540f))
    }

    @Test
    fun hiddenActionsLeaveNoButtonAndNoGap() {
        val tall = dock.frame.height
        assertTrue(dock.hide(setOf(DockAction.DRAG, DockAction.PAUSE)))
        assertEquals(
            listOf(
                DockAction.BACK,
                DockAction.HOME,
                DockAction.SWITCH,
                DockAction.SCROLL_UP,
                DockAction.SCROLL_DOWN,
                DockAction.RECENTER,
            ),
            dock.buttons.map { it.action },
        )
        // The rest close ranks and are centred again.
        assertEquals(button(DockAction.SCROLL_DOWN).bottom + 12, button(DockAction.RECENTER).top)
        assertEquals(1080 - dock.buttons.last().bounds.bottom, dock.buttons.first().bounds.top)
        assertEquals(tall - 2 * 112, dock.frame.height)
        // No press finds what is not there.
        dock.track(0f, 540f, true)
        var y = dock.frame.top.toFloat()
        while (y < dock.frame.bottom) {
            val action = dock.buttonAt(60f, y)
            assertTrue(action != DockAction.DRAG && action != DockAction.PAUSE)
            y += 4f
        }
    }

    @Test
    fun hidingTheSameAgainChangesNothing() {
        assertFalse(dock.hide(emptySet()))
        assertTrue(dock.hide(setOf(DockAction.PAUSE)))
        assertFalse(dock.hide(setOf(DockAction.PAUSE)))
        assertTrue(dock.hide(emptySet()))
        assertEquals(DockAction.entries, dock.buttons.map { it.action })
    }

    @Test
    fun aButtonThatIsHiddenUnderTheCursorIsNoLongerUnderIt() {
        dock.track(0f, 540f, true)
        val pause = button(DockAction.PAUSE)
        dock.track(pause.centerX.toFloat(), pause.centerY.toFloat(), true)
        assertEquals(DockAction.PAUSE, dock.hover)
        dock.hide(setOf(DockAction.PAUSE))
        assertNull(dock.hover)
    }

    @Test
    fun whereTheEdgeDoesNotStopTheCursorALittlePastItOpensTheDockToo() {
        // The dock's area lies inside a larger picture: the cursor can pass its left edge.
        val inner = Dock().apply {
            layout(IRect(1000, 0, 2920, 1080), 2f)
            shown = true
        }
        inner.track(1030f, 540f, true)
        assertFalse(inner.expanded)
        inner.track(900f, 540f, true)
        assertFalse(inner.expanded)
        // Jumped over the strip between two looks, and stopped just beyond it.
        inner.track(980f, 540f, true)
        assertTrue(inner.expanded)
        // Out there nothing is taken from what lies beside the area.
        assertFalse(inner.covers(980f, 540f))
        inner.track(900f, 540f, true)
        assertFalse(inner.expanded)
    }
}
