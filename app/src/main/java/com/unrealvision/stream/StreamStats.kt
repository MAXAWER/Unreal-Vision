package com.unrealvision.stream

import java.util.concurrent.atomic.AtomicLong

/**
 * How the stream is doing, sent to the listener once a second. "Last second" values describe the
 * window since the previous report; totals count from the start of the session.
 */
data class StreamStats(
    /** Stream size and rate as agreed with the host, and its codec (1 H.264, 2 HEVC). */
    val width: Int,
    val height: Int,
    val fps: Int,
    val codec: Int,
    /** Pictures shown per second, last second. */
    val shownFps: Float,
    /** Video and audio received, kbit/s, last second. */
    val receivedKbps: Int,
    /** Totals. */
    val framesShown: Int,
    val framesLost: Int,
    val packetsRecovered: Int,
    /** Last PING / PONG round trip. */
    val rttMicros: Int,
    /** Average time from a complete frame to its picture leaving the decoder, last second. */
    val decodeMicros: Int,
    /**
     * Average end-to-end delay, last second: capture on the PC to the picture leaving the decoder,
     * measured on the host's clock through PING / PONG. Before the clocks are matched it is
     * estimated as half the round trip + encoding + decoding. Scan-out to the glasses adds up to
     * one refresh period on top.
     */
    val latencyMicros: Int,
    /** As reported by the host (HOST_STATS). */
    val hostEncodeMicros: Int,
    val hostCaptureFps: Int,
    val hostBitrateKbps: Int,
)

/** Collects what [StreamStats] reports. Feeding is thread-safe; [snapshot] starts a new window. */
class StreamStatsTracker(startNanos: Long) {
    private val bytes = AtomicLong()
    private var windowStart = startNanos
    private var frames = 0
    private var decodeSum = 0L
    private var latencySum = 0L
    private var latencyCount = 0

    @Volatile var hostStats: UvProtocol.HostStats? = null

    @Volatile var framesShown = 0
        private set

    /** A picture left the decoder; [latencyMicros] < 0 when the clocks are not matched yet. */
    @Synchronized
    fun onFrameShown(decodeMicros: Int, latencyMicros: Int) {
        frames++
        framesShown++
        decodeSum += decodeMicros
        if (latencyMicros >= 0) {
            latencySum += latencyMicros
            latencyCount++
        }
    }

    fun onBytes(count: Int) {
        bytes.addAndGet(count.toLong())
    }

    @Synchronized
    fun snapshot(
        nowNanos: Long,
        width: Int,
        height: Int,
        fps: Int,
        codec: Int,
        framesLost: Int,
        packetsRecovered: Int,
        rttMicros: Int,
    ): StreamStats {
        val elapsed = (nowNanos - windowStart).coerceAtLeast(1)
        val host = hostStats
        val decode = if (frames > 0) (decodeSum / frames).toInt() else 0
        val latency = if (latencyCount > 0) {
            (latencySum / latencyCount).toInt()
        } else {
            rttMicros / 2 + (host?.encodeMicros ?: 0) + decode
        }
        val stats = StreamStats(
            width = width,
            height = height,
            fps = fps,
            codec = codec,
            shownFps = frames * 1e9f / elapsed,
            receivedKbps = (bytes.getAndSet(0) * 8 * 1_000_000 / elapsed).toInt(),
            framesShown = framesShown,
            framesLost = framesLost,
            packetsRecovered = packetsRecovered,
            rttMicros = rttMicros,
            decodeMicros = decode,
            latencyMicros = latency,
            hostEncodeMicros = host?.encodeMicros ?: 0,
            hostCaptureFps = host?.captureFps ?: 0,
            hostBitrateKbps = host?.bitrateKbps ?: 0,
        )
        windowStart = nowNanos
        frames = 0
        decodeSum = 0
        latencySum = 0
        latencyCount = 0
        return stats
    }
}
