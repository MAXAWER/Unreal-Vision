package com.unrealvision.stream

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamStatsTrackerTest {

    private val second = 1_000_000_000L

    @Test
    fun aWindowAveragesWhatWasShownInIt() {
        val tracker = StreamStatsTracker(startNanos = 0)
        repeat(60) { tracker.onFrameShown(decodeMicros = 4000, latencyMicros = 20_000) }
        tracker.onBytes(5_000_000)
        val stats = tracker.snapshot(second, 1920, 1080, 60, UvProtocol.CODEC_HEVC, framesLost = 2, packetsRecovered = 7, rttMicros = 3000)

        assertEquals(60f, stats.shownFps, 0.01f)
        assertEquals(40_000, stats.receivedKbps)
        assertEquals(4000, stats.decodeMicros)
        assertEquals(20_000, stats.latencyMicros)
        assertEquals(60, stats.framesShown)
        assertEquals(2, stats.framesLost)
        assertEquals(7, stats.packetsRecovered)
        assertEquals(3000, stats.rttMicros)
        assertEquals(1920, stats.width)
        assertEquals(UvProtocol.CODEC_HEVC, stats.codec)
    }

    @Test
    fun withoutASyncedClockTheLatencyIsEstimatedFromItsParts() {
        val tracker = StreamStatsTracker(startNanos = 0)
        tracker.snapshot(second, 1920, 1080, 60, 1, 0, 0, 0)
        tracker.hostStats = UvProtocol.HostStats(encodeMicros = 5000, captureFps = 60, bitrateKbps = 30_000)
        repeat(30) { tracker.onFrameShown(decodeMicros = 2000, latencyMicros = -1) }
        val stats = tracker.snapshot(second + second / 2, 1920, 1080, 60, 1, 0, 0, rttMicros = 3000)

        assertEquals(60f, stats.shownFps, 0.01f)
        // Half the round trip + encoding on the PC + decoding here.
        assertEquals(1500 + 5000 + 2000, stats.latencyMicros)
        assertEquals(30, stats.framesShown)
        assertEquals(5000, stats.hostEncodeMicros)
        assertEquals(30_000, stats.hostBitrateKbps)
    }

    @Test
    fun totalsKeepGrowingAcrossWindows() {
        val tracker = StreamStatsTracker(startNanos = 0)
        repeat(10) { tracker.onFrameShown(1000, 1000) }
        tracker.snapshot(second, 1, 1, 1, 1, 0, 0, 0)
        repeat(5) { tracker.onFrameShown(1000, 1000) }
        assertEquals(15, tracker.snapshot(2 * second, 1, 1, 1, 1, 0, 0, 0).framesShown)
        assertEquals(15, tracker.framesShown)
    }
}
