package com.unrealvision.stream

/**
 * Estimates the host's clock from PING / PONG round trips, to tell how old a picture is.
 *
 * Each PONG gives `offset = hostMicros − midpoint of the round trip`. Of the last [window] round
 * trips the fastest one is trusted (its error is at most half its own duration). Thread-safe.
 */
class ClockSync(private val window: Int = 8) {
    private val rtts = LongArray(window)
    private val offsets = LongArray(window)
    private var count = 0
    private var next = 0

    @Volatile var rttMicros: Int = 0
        private set

    @Volatile var offsetMicros: Long = 0
        private set

    @Volatile var hasEstimate: Boolean = false
        private set

    @Synchronized
    fun onPong(sentNanos: Long, hostMicros: Long, receivedNanos: Long) {
        val rtt = (receivedNanos - sentNanos) / 1000
        if (rtt < 0 || rtt > MAX_RTT_MICROS) return
        val midpoint = (sentNanos + receivedNanos) / 2 / 1000
        rtts[next] = rtt
        offsets[next] = hostMicros - midpoint
        next = (next + 1) % window
        if (count < window) count++
        var best = 0
        for (i in 1 until count) if (rtts[i] < rtts[best]) best = i
        offsetMicros = offsets[best]
        rttMicros = rtt.toInt()
        hasEstimate = true
    }

    /** The host's clock at phone time [phoneNanos] (`System.nanoTime()`), in microseconds. */
    fun hostMicrosAt(phoneNanos: Long): Long = phoneNanos / 1000 + offsetMicros

    /** Microseconds between a host time stamp (`u32`, wraps) and phone time [phoneNanos]. */
    fun ageMicros(hostTimeUs: Int, phoneNanos: Long): Int = hostMicrosAt(phoneNanos).toInt() - hostTimeUs

    private companion object {
        const val MAX_RTT_MICROS = 5_000_000L
    }
}
