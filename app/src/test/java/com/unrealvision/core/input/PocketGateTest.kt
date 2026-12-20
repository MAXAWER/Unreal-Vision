package com.unrealvision.core.input

import org.junit.Assert.*
import org.junit.Test

class PocketGateTest {
    @Test fun duplicateReadingsKeepOriginalDeadline() {
        val gate = PocketGate()
        assertNull(gate.sample(false))
        assertEquals(600L, gate.sample(true)!!)
        repeat(100) { assertNull(gate.sample(true)) }
        assertTrue(gate.covered)
        assertEquals(280L, gate.sample(false)!!)
        assertNull(gate.sample(false))
        assertFalse(gate.covered)
    }

    @Test fun nearDuringReleaseCancelsReleaseAndResetIsReusable() {
        val gate = PocketGate()
        gate.sample(true)
        gate.sample(false)
        gate.sample(true)
        assertTrue(gate.covered)
        gate.reset()
        assertFalse(gate.covered)
        assertNotNull(gate.sample(true))
    }
}
