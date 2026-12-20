package com.unrealvision.session

import android.os.SystemClock
import com.unrealvision.core.IRect
import com.unrealvision.core.input.DwellClicker
import com.unrealvision.core.input.RestTracker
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

    /** Where the cursor last stayed while the dock was closed: what its scroll buttons act on. */
    private val content = RestTracker()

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

    /** A click of our own is being made; it is not one of those that call a dwell off. */
    private var clicking = false

    private var area = IRect(0, 0, 0, 0)
    private var density = 0f
    private var lastX = Float.NaN
    private var lastY = Float.NaN
    private var shownProgress = 0f
    private var dirty = true

    /** How far the pending dwell click has come, 0..1. */
    val progress: Float get() = dwell.progress

    /** A dwell click is being waited for; the cursor has to stay in sight until it comes. */
    val dwellPending: Boolean get() = dwell.pending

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
    /** Whether resting clicks on the picture too, not only on the dock's buttons. */
    var dwellOnContent = false

    fun configure(
        bounds: IRect,
        uiDensity: Float,
        dockShown: Boolean,
        dwellOn: Boolean,
        dwellMs: Int,
        dwellEverywhere: Boolean = true,
    ) {
        dwellOnContent = dwellEverywhere
        if (bounds != area || uiDensity != density) {
            area = bounds
            density = uiDensity
            dock.layout(bounds, uiDensity)
            dwell.radius = DWELL_RADIUS_DP * uiDensity
            content.radius = dwell.radius
            dirty = true
        }
        if (dock.shown != dockShown) {
            dock.shown = dockShown
            dirty = true
        }
        // Dragging and pausing are things of the dwell click; without it they have nothing to do.
        if (dock.hide(if (dwellOn) emptySet() else DWELL_ACTIONS)) dirty = true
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
        // A pause is ended from the dock, so it cannot be left standing where there is none.
        if (paused && !dockShown) {
            paused = false
            dirty = true
        }
    }

    /** Follows the cursor. Returns true when the dock has to be redrawn. */
    fun onCursorMoved(): Boolean {
        val x = engine.x
        val y = engine.y
        val changed = dock.track(x, y, engine.visible) || dirty
        dirty = false
        // On the open dock the cursor is at the dock, not at anything behind it.
        val now = SystemClock.uptimeMillis()
        if (dock.expanded) {
            content.away(now)
        } else {
            content.at(x, y, now)
            lastX = x
            lastY = y
        }
        return changed
    }

    /**
     * The cursor was put somewhere instead of being pointed there: it has not arrived anywhere,
     * so no click is due for it, and what it was over before is left behind.
     */
    fun onCursorPlaced() {
        dwell.reset()
        content.clear()
        lastX = Float.NaN
        lastY = Float.NaN
    }

    /**
     * Something was asked for by other means (a key, a gesture on the phone, a mouse button):
     * the cursor resting where it does was not a request to click.
     */
    fun onOtherInput() {
        dwell.reset()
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
        val button = dock.buttonAt(x, y)
        // A button held by other means (a volume key) is not ours to click through, and neither
        // is what a finger or a wheel is scrolling. On the dock that does not count: its own
        // buttons scroll, too.
        val taken = (engine.pressed && !dragging) || (engine.gesturing && !onDock)
        val active = engine.visible && (!paused || onDock) && !taken && (onDock || dwellOnContent)
        val repeatable = button == DockAction.SCROLL_UP || button == DockAction.SCROLL_DOWN
        if (dwell.update(x, y, nowMs, active, repeatable, button)) clickAt(x, y)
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
                clicking = true
                engine.primaryDown()
                clicking = false
                dragging = engine.pressed
                if (!dragging) dragArmed = false
                actions.haptic()
                changed()
            }
            else -> {
                actions.haptic()
                clicking = true
                engine.click()
                clicking = false
            }
        }
    }

    /** A press is about to happen at ([x], [y]); true when the dock took it. */
    fun interceptPress(x: Float, y: Float): Boolean {
        // Pressed by other means (a tap, a key, a mouse): that is the click. The cursor having
        // rested here must not add one of its own.
        if (!clicking) dwell.reset()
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

    /**
     * Scrolls what the cursor was on before it went to the dock: the place it last stayed at for
     * a moment, or else the last one it was seen at, or else the middle of the picture.
     */
    private fun scroll(dy: Float) {
        var x = area.centerX.toFloat()
        var y = area.centerY.toFloat()
        if (content.known && engine.inBounds(content.x, content.y)) {
            x = content.x
            y = content.y
        } else if (!lastX.isNaN() && !lastY.isNaN() && engine.inBounds(lastX, lastY)) {
            x = lastX
            y = lastY
        }
        engine.glide(0f, dy, x, y)
    }

    private companion object {
        const val DWELL_RADIUS_DP = 13f

        /** Buttons that only mean something while resting the cursor clicks. */
        val DWELL_ACTIONS = setOf(DockAction.DRAG, DockAction.PAUSE)
    }
}
