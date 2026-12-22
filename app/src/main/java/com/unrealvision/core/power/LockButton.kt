package com.unrealvision.core.power

/**
 * What the phone's power button means while the glasses are in use. Pure logic: it is told about
 * presses, time and the device, and answers with what is to be done, in order.
 *
 * [passive]: Android sees the button as well (the short press was switched off in its settings),
 * so nothing is ever handed on to it from here.
 */
class LockButton(
    private val passive: Boolean = false,
    private val longPressMs: Long = LONG_PRESS_MS,
) {
    enum class State {
        /** Not in charge: the button is Android's. */
        IDLE,
        LIT, LIT_DOWN,
        DARK, WAKE_DOWN,
        /** The long press went to Android; waiting for the release. */
        MENU,
        /** The device sleeps: Android needs the button to wake up. */
        ASLEEP,
    }

    enum class Action { GRAB, RELEASE, PANEL_OFF, PANEL_ON, MENU_DOWN, MENU_UP, STRAY_UP, SOS }

    var state = State.IDLE
        private set
    val dark: Boolean get() = state == State.DARK
    private var downAt = 0L

    /** Start times of the presses that followed each other quickly, newest last. */
    val taps = ArrayList<Long>()

    /** When [tick] wants to be called next, or -1. */
    val deadline: Long
        get() = if (state == State.LIT_DOWN || state == State.WAKE_DOWN) downAt + longPressMs else -1L

    fun arm(panelOff: Boolean): List<Action> {
        if (state != State.IDLE && state != State.ASLEEP) return emptyList()
        taps.clear()
        state = if (panelOff) State.DARK else State.LIT
        return listOf(Action.GRAB)
    }

    fun disarm(): List<Action> {
        val before = state
        state = State.IDLE
        return when (before) {
            State.IDLE, State.ASLEEP -> emptyList()
            State.MENU -> if (passive) listOf(Action.RELEASE) else listOf(Action.MENU_UP, Action.RELEASE)
            State.DARK -> listOf(Action.RELEASE, Action.PANEL_ON)
            else -> listOf(Action.RELEASE)
        }
    }

    fun down(now: Long): List<Action> {
        if (taps.isNotEmpty() && now - taps.last() >= TAP_GAP_MS) taps.clear()
        when (state) {
            State.LIT, State.DARK -> {}
            else -> return emptyList()
        }
        taps += now
        val wasDark = state == State.DARK
        if (taps.size >= SOS_TAPS) {
            // The way out, and Android's emergency gesture: the button goes back at once.
            state = State.IDLE
            return listOf(Action.RELEASE, Action.PANEL_ON, Action.SOS)
        }
        downAt = now
        state = if (wasDark) State.WAKE_DOWN else State.LIT_DOWN
        // Lighting up need not wait for the release, and a menu needs a lit screen anyway.
        return if (wasDark) listOf(Action.PANEL_ON) else emptyList()
    }

    fun up(): List<Action> = when (state) {
        State.LIT_DOWN -> { state = State.DARK; listOf(Action.PANEL_OFF) }
        State.WAKE_DOWN -> { state = State.LIT; emptyList() }
        State.MENU -> { state = State.LIT; if (passive) emptyList() else listOf(Action.MENU_UP) }
        // Pressed before the button was taken over: Android still waits for this release.
        State.LIT, State.DARK -> if (passive) emptyList() else listOf(Action.STRAY_UP)
        State.IDLE, State.ASLEEP -> emptyList()
    }

    fun tick(now: Long): List<Action> {
        val at = deadline
        if (at < 0 || now < at) return emptyList()
        state = State.MENU
        taps.clear()
        return if (passive) emptyList() else listOf(Action.MENU_DOWN)
    }

    /** The panel was switched by something else: a button on the screen, or Android itself. */
    fun panelChanged(off: Boolean) {
        when {
            state == State.LIT && off -> state = State.DARK
            state == State.DARK && !off -> state = State.LIT
        }
    }

    /** The device went to sleep or woke up. Asleep, only Android can make use of the button. */
    fun interactive(on: Boolean): List<Action> = when {
        !on && state != State.IDLE && state != State.ASLEEP -> {
            val menu = state == State.MENU && !passive
            state = State.ASLEEP
            if (menu) listOf(Action.MENU_UP, Action.RELEASE) else listOf(Action.RELEASE)
        }
        // Android has powered the panel up by itself.
        on && state == State.ASLEEP -> { state = State.LIT; taps.clear(); listOf(Action.GRAB) }
        else -> emptyList()
    }

    companion object {
        const val LONG_PRESS_MS = 500L
        const val TAP_GAP_MS = 300L
        const val SOS_TAPS = 5
    }
}
