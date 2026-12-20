package com.unrealvision.input

import com.unrealvision.core.IRect

/** What the buttons of the hands-free dock do. */
enum class DockAction(val label: String) {
    BACK("Назад"),
    HOME("Домой"),
    SWITCH("Окна"),
    SCROLL_UP("Вверх"),
    SCROLL_DOWN("Вниз"),
    DRAG("Тянуть"),
    RECENTER("Центр"),
    PAUSE("Пауза"),
}

/**
 * A column of buttons at the left edge of the picture on the glasses, for doing by pointing what
 * otherwise takes a gesture on the phone: back, home, switching apps, scrolling, dragging.
 *
 * It keeps out of the way as a thin strip and opens when the cursor comes to that strip. Closed,
 * it takes nothing else from the picture: whatever lies where the buttons will appear can still
 * be pointed at and pressed. This class only holds the geometry and state; it is drawn by a view
 * and acted on by the session.
 */
class Dock {
    class Button(val action: DockAction) {
        var bounds = IRect(0, 0, 0, 0)
    }

    private val all: List<Button> = DockAction.entries.map { Button(it) }

    /** The buttons on show, from top to bottom. */
    var buttons: List<Button> = all
        private set

    /** Whether the dock is shown at all. */
    var shown = false

    /** Open (buttons) or closed (a strip). */
    var expanded = false
        private set

    /** The button under the cursor, if any. */
    var hover: DockAction? = null
        private set

    /** The strip drawn while closed. */
    var handle = IRect(0, 0, 0, 0)
        private set

    /** The buttons' common frame. */
    var frame = IRect(0, 0, 0, 0)
        private set

    var buttonSize = 0
        private set

    private var area = IRect(0, 0, 0, 0)
    private var density = 0f
    private var hidden: Set<DockAction> = emptySet()
    private var openZone = IRect(0, 0, 0, 0)
    private var keepZone = IRect(0, 0, 0, 0)

    /** Places the dock at the left edge of [area], centred vertically, for a UI of [density]. */
    fun layout(area: IRect, density: Float) {
        if (area.isEmpty) return
        this.area = area
        this.density = density
        if (buttons.isEmpty()) {
            frame = IRect(area.left, area.top, area.left, area.top)
            handle = frame
            openZone = frame
            keepZone = frame
            return
        }
        val gap = (GAP_DP * density).toInt()
        val margin = (MARGIN_DP * density).toInt()
        // Small enough that all buttons fit the height, however small the area is.
        val fitting = (area.height - 2 * margin - gap * (buttons.size - 1)) / buttons.size
        val size = minOf((BUTTON_DP * density).toInt(), fitting).coerceAtLeast(1)
        buttonSize = size
        val total = buttons.size * size + (buttons.size - 1) * gap
        val left = area.left + margin
        var top = area.top + (area.height - total) / 2
        frame = IRect(left - margin / 2, top - margin / 2, left + size + margin / 2, top + total + margin / 2)
        for (button in buttons) {
            button.bounds = IRect.ofSize(left, top, size, size)
            top += size + gap
        }
        val strip = (HANDLE_DP * density).toInt().coerceAtLeast(2)
        handle = IRect(area.left, frame.top + total / 4, area.left + strip, frame.bottom - total / 4)
        // Inside the area only the strip opens the dock. Where the area's edge does not stop the
        // cursor, one that is pushed a little past it opens the dock as well: a strip this thin
        // is easily jumped between two looks at a moving cursor.
        val overshoot = size / 2
        openZone = IRect(area.left - overshoot, frame.top, handle.right, frame.bottom)
        keepZone = IRect(area.left - overshoot, frame.top - size, frame.right + size, frame.bottom + size)
    }

    /**
     * Leaves [actions] out of the dock: what they do is not on offer right now. The remaining
     * buttons close ranks. Returns true when that changed the dock.
     */
    fun hide(actions: Set<DockAction>): Boolean {
        if (actions == hidden) return false
        hidden = actions
        buttons = all.filter { it.action !in actions }
        if (hover in actions) hover = null
        layout(area, density)
        return true
    }

    /** Follows the cursor. Returns true when the dock's look changed. */
    fun track(x: Float, y: Float, cursorVisible: Boolean): Boolean {
        val wasExpanded = expanded
        val wasHover = hover
        if (!shown || !cursorVisible) {
            expanded = false
            hover = null
        } else {
            // Opens at the strip on the very edge, and then stays open over a wider zone.
            expanded = if (expanded) keepZone.contains(x, y) else openZone.contains(x, y)
            hover = if (expanded) buttons.firstOrNull { it.bounds.contains(x, y) }?.action else null
        }
        return expanded != wasExpanded || hover != wasHover
    }

    /** The button a press at ([x], [y]) would hit; none while the dock is closed. */
    fun buttonAt(x: Float, y: Float): DockAction? {
        if (!shown || !expanded) return null
        return buttons.firstOrNull { it.bounds.contains(x, y) }?.action
    }

    /** True where a press belongs to the dock even if it misses the buttons. */
    fun covers(x: Float, y: Float): Boolean = shown && expanded && frame.contains(x, y)

    private companion object {
        const val BUTTON_DP = 50f
        const val GAP_DP = 6f
        const val MARGIN_DP = 8f
        const val HANDLE_DP = 4f
    }
}
