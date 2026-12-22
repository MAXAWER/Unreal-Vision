package com.unrealvision.core.input

/**
 * The two brightness buttons of the glasses as controls: up clicks, down goes back, and down
 * straight after up puts everything straight ahead. The glasses report a press when it happens
 * and no release, so there is nothing to hold.
 */
class GlassesKeys {
    enum class Meaning { CLICK, BACK, CENTRE }

    private var upAt = NEVER

    fun onPress(up: Boolean, nowMs: Long): Meaning {
        if (up) {
            upAt = nowMs
            return Meaning.CLICK
        }
        val both = upAt != NEVER && nowMs - upAt <= TOGETHER_MS
        upAt = NEVER
        return if (both) Meaning.CENTRE else Meaning.BACK
    }

    private companion object {
        const val NEVER = Long.MIN_VALUE
        const val TOGETHER_MS = 400L
    }
}
