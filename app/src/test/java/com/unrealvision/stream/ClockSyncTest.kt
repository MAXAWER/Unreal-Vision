package com.unrealvision.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockSyncTest {

    private val ms = 1_000_000L

    @Test
    fun theOffsetComesFromTheMidpointOfTheRoundTrip() {
        val sync = ClockSync()
        assertFalse(sync.hasEstimate)
        // Host clock = phone clock + 5 s; 1 ms each way.
        sync.onPong(sentNanos = 10 * ms, hostMicros = 11_000 + 5_000_000, receivedNanos = 12 * ms)
        assertTrue(sync.hasEstimate)
        assertEquals(2000, sync.rttMicros)
        assertEquals(5_000_000L, sync.offsetMicros)
    }

    @Test
    fun theFastestRecentRoundTripWins() {
        val sync = ClockSync()
        sync.onPong(10 * ms, 11_000 + 5_000_000, 12 * ms)
        // A slow, lopsided round trip (1 ms there, 19 ms back) would be 9 ms off.
        sync.onPong(1000 * ms, 1_001_000 + 5_000_000, 1020 * ms)
        assertEquals(20_000, sync.rttMicros)
        assertEquals(5_000_000L, sync.offsetMicros)
    }

    @Test
    fun oldSamplesLeaveTheWindow() {
        val sync = ClockSync(window = 2)
        sync.onPong(10 * ms, 11_000 + 5_000_000, 12 * ms)
        sync.onPong(100 * ms, 104_000 + 5_000_100, 108 * ms)
        sync.onPong(200 * ms, 204_000 + 5_000_100, 208 * ms)
        assertEquals(5_000_100L, sync.offsetMicros)
    }

    @Test
    fun impossibleRoundTripsAreIgnored() {
        val sync = ClockSync()
        sync.onPong(20 * ms, 0, 10 * ms)
        assertFalse(sync.hasEstimate)
    }

    @Test
    fun theAgeOfAPictureIsMeasuredOnTheHostClock() {
        val sync = ClockSync()
        sync.onPong(10 * ms, 11_000 + 5_000_000, 12 * ms)
        // Captured when the phone's clock read 30 ms; now it reads 50 ms.
        val captured = (30_000L + 5_000_000L).toInt()
        assertEquals(20_000, sync.ageMicros(captured, 50 * ms))
    }

    @Test
    fun theAgeSurvivesTheHostClockWrapping() {
        val sync = ClockSync()
        // Host clock just below 2^32 microseconds at phone time 10 ms.
        val hostAtTen = (1L shl 32) - 5_000
        sync.onPong(9 * ms, hostAtTen, 11 * ms)
        val captured = (hostAtTen - 2_000).toInt()
        // 8 ms later the host clock has wrapped past zero.
        assertEquals(10_000, sync.ageMicros(captured, 18 * ms))
    }
}
