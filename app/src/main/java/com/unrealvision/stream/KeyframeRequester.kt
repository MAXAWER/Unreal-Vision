package com.unrealvision.stream

/**
 * Paces KEYFRAME_REQUEST: at most one per [intervalNanos] (250 ms), and none in the first
 * interval after the start, when the host sends a keyframe by itself.
 */
class KeyframeRequester(startNanos: Long, private val intervalNanos: Long = 250_000_000L) {
    private var last = startNanos

    fun shouldRequest(needed: Boolean, nowNanos: Long): Boolean {
        if (!needed || nowNanos - last < intervalNanos) return false
        last = nowNanos
        return true
    }
}
