package com.unrealvision.core.input

/**
 * Debounces both edges. Identical sensor samples leave the original deadline
 * intact, including on phones which continuously stream the proximity value.
 */
class PocketGate {
    var covered = false
        private set

    fun sample(near: Boolean): Long? {
        if (near == covered) return null
        covered = near
        return if (near) ENTER_MS else EXIT_MS
    }

    fun reset() { covered = false }

    companion object {
        const val ENTER_MS = 600L
        const val EXIT_MS = 280L
    }
}
