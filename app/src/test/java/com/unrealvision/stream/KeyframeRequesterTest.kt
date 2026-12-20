package com.unrealvision.stream

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyframeRequesterTest {

    private val ms = 1_000_000L

    @Test
    fun requestsAreAtLeastAQuarterSecondApart() {
        val requester = KeyframeRequester(startNanos = 0)
        // The host sends a keyframe first by itself: no request right after the start.
        assertFalse(requester.shouldRequest(true, 100 * ms))
        assertTrue(requester.shouldRequest(true, 250 * ms))
        assertFalse(requester.shouldRequest(true, 300 * ms))
        assertFalse(requester.shouldRequest(true, 499 * ms))
        assertTrue(requester.shouldRequest(true, 500 * ms))
    }

    @Test
    fun nothingIsRequestedWhenNothingIsNeeded() {
        val requester = KeyframeRequester(startNanos = 0)
        assertFalse(requester.shouldRequest(false, 10_000 * ms))
        assertTrue(requester.shouldRequest(true, 10_001 * ms))
    }
}
