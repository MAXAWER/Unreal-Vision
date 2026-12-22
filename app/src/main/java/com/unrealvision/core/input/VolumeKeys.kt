package com.unrealvision.core.input

/**
 * The volume keys (the phone's, or those of a headset) as buttons.
 *
 * Volume up is the pointer's button: a press is a click, holding it drags. Volume down goes back,
 * or home when held. Both together, in either order, put the screen and the cursor straight ahead.
 *
 * A key that was taken from the system when it went down is taken when it comes up as well, and
 * one that was left to the system is left to it throughout.
 */
class VolumeKeys(private val sink: IntentSink, private val host: Host) {
    interface Host {
        /** Shows a head pointer that rests. True when that was all this press is to do. */
        fun wakePointer(): Boolean

        /** Lets go of whatever the pointer holds, without a click. */
        fun dropPress()

        fun haptic(strong: Boolean)

        /** Calls [held] after [HOLD_MS], unless [cancelWait] comes first. */
        fun waitForHold()

        fun cancelWait()
    }

    private var upTaken = false
    private var downTaken = false

    /** Volume up is holding the pointer's button down. */
    private var upHeld = false

    /** Volume down has done its part for this press (or is not down). */
    private var downUsed = true

    /** Returns true when the key is used up. [wanted]: there is a picture to use the keys on. */
    fun onKey(up: Boolean, down: Boolean, repeat: Boolean, wanted: Boolean): Boolean {
        val taken = if (up) upTaken else downTaken
        if (down) {
            // A key that is held down repeats: more of what its first press was.
            if (repeat) return taken
            if (up) upTaken = wanted else downTaken = wanted
            if (!wanted) return false
            if (up) onUpPressed() else onDownPressed()
            return true
        }
        if (!taken) return false
        if (up) {
            upTaken = false
            if (upHeld) sink.release(PointerButton.PRIMARY)
            upHeld = false
        } else {
            downTaken = false
            host.cancelWait()
            if (!downUsed) sink.act(Act.BACK)
            downUsed = true
        }
        return true
    }

    private fun onUpPressed() {
        if (downTaken) {
            // The other key of the pair is down already: this is the two together, not a click.
            host.cancelWait()
            if (!downUsed) {
                downUsed = true
                together()
            }
            return
        }
        if (host.wakePointer()) return
        upHeld = true
        sink.press(PointerButton.PRIMARY)
    }

    private fun onDownPressed() {
        host.cancelWait()
        if (upTaken) {
            downUsed = true
            // Whatever the first key took hold of is let go without a click.
            if (upHeld) host.dropPress()
            upHeld = false
            together()
        } else {
            downUsed = false
            host.waitForHold()
        }
    }

    private fun together() {
        sink.act(Act.RECENTER)
        host.haptic(true)
    }

    /** Volume down has been held long enough. */
    fun held() {
        if (downUsed) return
        downUsed = true
        host.haptic(true)
        sink.act(Act.HOME)
    }

    /** Forgets keys that are down: whoever reported them is gone, and so is their release. */
    fun release() {
        host.cancelWait()
        if (upHeld) sink.release(PointerButton.PRIMARY)
        upHeld = false
        downUsed = true
        upTaken = false
        downTaken = false
    }

    companion object {
        const val HOLD_MS = 600L
    }
}
