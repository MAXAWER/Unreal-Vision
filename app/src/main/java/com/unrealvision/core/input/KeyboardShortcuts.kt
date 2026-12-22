package com.unrealvision.core.input

/**
 * The shortcuts of a PC, taken out of the stream of keys before an app sees them. Everything with
 * the Windows key belongs to the desktop, known or not: Android has uses of its own for it (Meta+L
 * locks the phone). Everything else goes on to the app, except what is listed here.
 *
 * A computer's window has a use for every key itself, the Windows key included. There only the
 * Windows key together with Ctrl is ours, so that a hand on the keyboard always finds the way out.
 */
class KeyboardShortcuts(private val sink: IntentSink) {
    /** Keys whose press was taken; their release is taken as well, whatever the modifiers are then. */
    private val taken = HashSet<Int>()
    private var metaAlone = false
    private var switching = false

    // Alt+Shift or Ctrl+Shift, pressed and let go without anything else: the other layout.
    private var chordAlone = false

    /** Returns true when the key is used up. [remote]: a computer's window is active and gets the rest. */
    fun onKey(keyCode: Int, metaState: Int, down: Boolean, repeat: Boolean, remote: Boolean): Boolean {
        val meta = metaState and Keys.WITH_META != 0
        val alt = metaState and Keys.WITH_ALT != 0
        val shift = metaState and Keys.WITH_SHIFT != 0
        val ctrl = metaState and Keys.WITH_CTRL != 0

        when (keyCode) {
            Keys.META_LEFT, Keys.META_RIGHT -> {
                chordAlone = false
                if (!down) {
                    if (metaAlone) sink.act(Act.HOME)
                    metaAlone = false
                    return taken.remove(keyCode)
                }
                if (!repeat && !remote) {
                    metaAlone = true
                    taken += keyCode
                }
                return keyCode in taken
            }
            Keys.ALT_LEFT, Keys.ALT_RIGHT, Keys.SHIFT_LEFT, Keys.SHIFT_RIGHT, Keys.CTRL_LEFT, Keys.CTRL_RIGHT -> {
                if (down) {
                    // The state of a modifier's own press already includes it.
                    if (!repeat) chordAlone = shift && (alt != ctrl) && !meta
                } else {
                    if (chordAlone && !remote) sink.act(Act.LAYOUT_SWITCH)
                    chordAlone = false
                    if (switching && (keyCode == Keys.ALT_LEFT || keyCode == Keys.ALT_RIGHT)) {
                        switching = false
                        sink.act(Act.SWITCH_COMMIT)
                    }
                }
                return false
            }
        }

        if (!down) return taken.remove(keyCode)
        metaAlone = false
        chordAlone = false
        if (repeat) return keyCode in taken

        val used = when {
            meta && (!remote || ctrl) -> {
                withMeta(keyCode, shift, ctrl)
                true
            }
            remote -> false
            alt && !ctrl && keyCode == Keys.TAB -> {
                switching = true
                sink.act(Act.SWITCH_STEP, if (shift) -1 else 1)
                true
            }
            alt && !ctrl && keyCode == Keys.F4 -> {
                sink.act(Act.CLOSE_WINDOW)
                true
            }
            else -> false
        }
        if (used) taken += keyCode
        return used
    }

    private fun withMeta(keyCode: Int, shift: Boolean, ctrl: Boolean) {
        when (keyCode) {
            Keys.TAB -> sink.act(Act.OVERVIEW)
            Keys.LEFT, Keys.RIGHT -> {
                val side = if (keyCode == Keys.LEFT) -1 else 1
                sink.act(if (shift) Act.WINDOW_TO_SCREEN else if (ctrl) Act.LOOK else Act.SNAP, side)
            }
            Keys.UP -> sink.act(Act.SNAP, 2)
            Keys.DOWN -> sink.act(Act.SNAP, 0)
            Keys.EQUALS, Keys.PLUS, Keys.NUMPAD_PLUS -> sink.act(Act.ZOOM, 1)
            Keys.MINUS, Keys.NUMPAD_MINUS -> sink.act(Act.ZOOM, -1)
            Keys.C, Keys.MOVE_HOME -> sink.act(Act.RECENTER)
            Keys.D -> sink.act(Act.HOME)
            Keys.Q -> sink.act(Act.CLOSE_WINDOW)
            Keys.A, Keys.I, Keys.N -> sink.act(Act.QUICK_PANEL)
            Keys.H -> sink.act(Act.LISTEN_START)
            Keys.L -> sink.act(Act.PHONE_SCREEN)
            Keys.SPACE -> sink.act(Act.LAYOUT_SWITCH, if (shift) -1 else 1)
            Keys.ESCAPE, Keys.BACKSPACE -> sink.act(Act.BACK)
            in Keys.DIGIT_1..Keys.DIGIT_9 -> sink.act(Act.DOCK_APP, keyCode - Keys.DIGIT_0)
        }
    }

    /** The keyboard is gone: what was held is not any more. */
    fun reset() {
        if (switching) sink.act(Act.SWITCH_COMMIT)
        switching = false
        metaAlone = false
        chordAlone = false
        taken.clear()
    }
}
