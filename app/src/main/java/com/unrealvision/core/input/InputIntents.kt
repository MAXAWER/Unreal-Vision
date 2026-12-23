package com.unrealvision.core.input

enum class PointerButton { PRIMARY, SECONDARY, MIDDLE }

/** Things that happen once. The number that goes with one means what its comment says. */
enum class Act {
    BACK, HOME, OVERVIEW,

    /** Next (+1) or previous (-1) window, at once. */
    WINDOW_STEP,

    /** Alt+Tab: moves the choice by +1 / -1 while Alt stays down; [SWITCH_COMMIT] takes it. */
    SWITCH_STEP, SWITCH_COMMIT,
    CLOSE_WINDOW,

    /** A step as with the arrows of a PC: to the left (-1), to the right (+1), up (2) or down (0). */
    SNAP,

    /** The whole screen (1), the window's own size (0) or into the dock (-1), wherever it is now. */
    WINDOW_SIZE,

    /** The active window goes to the screen on the left (-1) or right (+1). */
    WINDOW_TO_SCREEN,

    /** Turns to the screen or window on the left (-1) or right (+1). */
    LOOK,

    /** Larger (+1) or smaller (-1): the window's distance in space, its content in a desktop. */
    ZOOM,
    RECENTER,

    /** The n-th app of the dock or taskbar, from 1. */
    DOCK_APP,
    QUICK_PANEL,

    /** Android's own keys, sent to the active window: the argument is the key code. */
    KEY,
    LAYOUT_SWITCH,

    /** +1 / -1 steps, 0 mutes. */
    VOLUME,
    LISTEN_START, LISTEN_STOP,

    /** Phone panel dark or lit; the glasses go on either way. */
    PHONE_SCREEN,

    /** The gamepad goes to the app (1) or back to the pointer (0). */
    PAD_TO_APP,
}

/** Where every device's wishes end up. Implemented once, by the session, on the main thread. */
interface IntentSink {
    /** Relative, in pixels of the scene, acceleration already applied. */
    fun move(dx: Float, dy: Float)

    fun press(button: PointerButton)

    fun release(button: PointerButton)

    /** In notches of a wheel: positive scrolls towards the top / the left. Fractions are normal. */
    fun scroll(horizontal: Float, vertical: Float)

    fun act(act: Act, argument: Int = 0)
}
