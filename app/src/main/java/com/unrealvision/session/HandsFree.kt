package com.unrealvision.session

import com.unrealvision.core.IRect
import com.unrealvision.core.input.DwellClicker
import com.unrealvision.input.CursorEngine
import com.unrealvision.input.Dock
import com.unrealvision.input.DockAction

/**
 * Control without a finger on the phone: clicking by letting the cursor rest ("dwell"), and a
 * dock of buttons on the glasses for what otherwise takes a gesture on the touchpad.
 */
class HandsFree(private val engine: CursorEngine, private val actions: Actions) {

    interface Actions {
        fun back()

        fun home()

        fun switchApp()

        fun recenter()

        fun haptic()

        /** How far one press of a scroll button moves the content, in pixels. */
        fun scrollStep(): Float

        /** The dock's look changed without the cursor moving; it has to be drawn again. */
        fun dockChanged()
    }

    val dock = Dock()
    private val dwell = DwellClicker()

    /** Whether resting the cursor clicks. */
    var dwellEnabled = false
        private set

    /** Dwell clicks are held back until the user resumes them from the dock. */
    var paused = false
        private set

    /** The next dwell click takes hold of what is under the cursor; the one after lets go. */
    var dragArmed = false
        private set
    private var dragging = false

    private var area = IRect(0, 0, 0, 0)
    private var density = 0f
    private var contentX = Float.NaN
    private var contentY = Float.NaN
    private var shownProgress = 0f
    private var dirty = true

    /** How far the pending dwell click has come, 0..1. */
    val progress: Float get() = dwell.progress

    /** Dock actions currently switched on, for drawing. */
    val activeActions: Set<DockAction>
        get() = buildSet {
            if (paused) add(DockAction.PAUSE)
            if (dragArmed || dragging) add(DockAction.DRAG)
        }

    /**
     * Brings the dock and the dwell timer in line with the settings. [bounds] is the area the
     * cursor moves in, [uiDensity] the scale of the interface on the glasses.
     */
    fun configure(bounds: IRect, uiDensity: Float, dockShown: Boolean, dwellOn: Boolean, dwellMs: Int) {
        if (bounds != area || uiDensity != density) {
            area = bounds
            density = uiDensity
            dock.layout(bounds, uiDensity)
            dwell.radius = DWELL_RADIUS_DP * uiDensity
            dirty = true
        }
        if (dock.shown != dockShown) {
            dock.shown = dockShown
            dirty = true
        }
        dwell.dwellMs = dwellMs.toLong().coerceIn(300L, 5000L)
        if (dwellEnabled != dwellOn) {
            dwellEnabled = dwellOn
            dwell.reset()
            if (!dwellOn) {
                // Whatever dwelling had hold of must not stay held, and a pause must not outlive it.
                release()
                paused = false
                changed()
            }
        }
    }

    /** Follows the cursor. Returns true when the dock has to be redrawn. */
    fun onCursorMoved(): Boolean {
        if (!dock.expanded) {
            contentX = engine.x
            contentY = engine.y
        }
        val changed = dock.track(engine.x, engine.y, engine.visible) || dirty
        dirty = false
        return changed
    }

    private fun changed() {
        dirty = true
        actions.dockChanged()
    }

    /** Advances the dwell timer. Returns true when the cursor's ring has to be redrawn. */
    fun frame(nowMs: Long): Boolean {
        if (!dwellEnabled) return false
        if (dragging && !engine.pressed) {
            // Something else ended the drag (the picture under the cursor was replaced).
            dragging = false
            dragArmed = false
            changed()
        }
        val x = engine.x
        val y = engine.y
        val onDock = dock.covers(x, y)
        // A button held by other means (a volume key) is not ours to click through.
        val active = engine.visible && (!paused || onDock) && (!engine.pressed || dragging)
        val repeatable = dock.hover == DockAction.SCROLL_UP || dock.hover == DockAction.SCROLL_DOWN
        if (dwell.update(x, y, nowMs, active, repeatable)) clickAt(x, y)
        val progress = dwell.progress
        if (progress == shownProgress) return false
        shownProgress = progress
        return true
    }

    private fun clickAt(x: Float, y: Float) {
        val action = dock.buttonAt(x, y)
        when {
            // Handled here rather than through a click, so that it also works mid-drag.
            action != null -> perform(action)
            dock.covers(x, y) -> {}
            dragging -> {
                release()
                actions.haptic()
            }
            dragArmed -> {
                engine.primaryDown()
                dragging = engine.pressed
                if (!dragging) dragArmed = false
                actions.haptic()
                changed()
            }
            else -> {
                actions.haptic()
                engine.click()
            }
        }
    }

    /** A press is about to happen at ([x], [y]); true when the dock took it. */
    fun interceptPress(x: Float, y: Float): Boolean {
        val action = dock.buttonAt(x, y)
        if (action != null) {
            perform(action)
            return true
        }
        return dock.covers(x, y)
    }

    /** Lets go of whatever a dwell drag is holding. */
    fun release() {
        val was = dragging || dragArmed
        if (dragging) engine.primaryUp()
        dragging = false
        dragArmed = false
        if (was) changed()
    }

    private fun perform(action: DockAction) {
        actions.haptic()
        when (action) {
            DockAction.BACK -> actions.back()
            DockAction.HOME -> actions.home()
            DockAction.SWITCH -> actions.switchApp()
            DockAction.SCROLL_UP -> scroll(actions.scrollStep())
            DockAction.SCROLL_DOWN -> scroll(-actions.scrollStep())
            DockAction.DRAG -> if (dragging || dragArmed) release() else dragArmed = true
            DockAction.RECENTER -> actions.recenter()
            DockAction.PAUSE -> {
                paused = !paused
                if (paused) release()
            }
        }
        changed()
    }

    /** Scrolls what the cursor was on before it went to the dock. */
    private fun scroll(dy: Float) {
        var x = contentX
        var y = contentY
        if (x.isNaN() || y.isNaN() || !area.contains(x, y) || dock.covers(x, y)) {
            x = area.centerX.toFloat()
            y = area.centerY.toFloat()
        }
        engine.glide(0f, dy, x, y)
    }

    private companion object {
        const val DWELL_RADIUS_DP = 13f
    }
}
