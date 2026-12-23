package com.unrealvision.core.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageGateTest {
    private val gate = MessageGate()

    @Test
    fun `the same words are not said twice within a minute`() {
        assertTrue(gate.admits("Нет связи с очками", 0, asked = false))
        assertFalse(gate.admits("Нет связи с очками", 59_999, asked = false))
        assertTrue(gate.admits("Окно не открылось", 1_000, asked = false))
        assertTrue(gate.admits("Нет связи с очками", 60_000, asked = false))
    }

    @Test
    fun `whoever asks is answered, and that counts as said`() {
        assertTrue(gate.admits("Громкость 40 %", 0, asked = true))
        assertTrue(gate.admits("Громкость 40 %", 100, asked = true))
        assertFalse(gate.admits("Громкость 40 %", 60_050, asked = false))
    }

    @Test
    fun `long messages and those with a button stay longer`() {
        assertTrue(MessageGate.readingTime("Да", action = false) < 4_000)
        assertEquals(7_000, MessageGate.readingTime("Окно не открылось", action = true))
        assertTrue(MessageGate.readingTime("a".repeat(70), action = false) > 7_000)
        assertEquals(12_000, MessageGate.readingTime("a".repeat(900), action = false))
    }
}
