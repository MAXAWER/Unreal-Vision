package com.unrealvision.core.input

/**
 * Who moves the pointer. There is no mode to choose: a hand on something beats the head, and the
 * head points when there is nothing for a hand (or when it is asked to, with a nod).
 */
class PointerArbiter {
    enum class Source { MOUSE, GAMEPAD, TOUCHPAD, HEAD }

    /** Something for a hand is there: a mouse, a gamepad, a touchpad that is lit. */
    var handDevice = false
        set(value) {
            if (field == value) return
            field = value
            if (value) headAsked = false
        }

    /** What moved the pointer last. */
    var last = Source.HEAD
        private set

    private var lastHand = NEVER
    private var headAsked = false

    fun moved(source: Source, nowMs: Long) {
        last = source
        if (source == Source.HEAD) return
        lastHand = nowMs
        headAsked = false
    }

    /**
     * A nod: the head takes over although a mouse is there. Not while a hand is at work, whose
     * owner nods at somebody else. Returns whether the head has the pointer now.
     */
    fun askHead(nowMs: Long): Boolean {
        if (lastHand != NEVER && nowMs - lastHand < ASK_AFTER_MS) return false
        headAsked = true
        return true
    }

    fun headPoints(nowMs: Long): Boolean =
        headAsked || (!handDevice && (lastHand == NEVER || nowMs - lastHand > TOUCHPAD_HOLD_MS))

    /**
     * On wide desktops the pointer gets lost. Moved again after a pause while it is out of sight,
     * it starts from the middle of what the user looks at.
     */
    fun fetchPointer(nowMs: Long, inSight: Boolean): Boolean =
        !inSight && (lastHand == NEVER || nowMs - lastHand > FETCH_AFTER_MS)

    private companion object {
        const val NEVER = Long.MIN_VALUE
        const val TOUCHPAD_HOLD_MS = 2500L
        const val ASK_AFTER_MS = 2500L
        const val FETCH_AFTER_MS = 1200L
    }
}
