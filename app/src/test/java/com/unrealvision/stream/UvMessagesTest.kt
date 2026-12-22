package com.unrealvision.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UvMessagesTest {

    @Test
    fun everyRejectReasonHasItsOwnMessage() {
        val messages = (1..7).map { UvMessages.reject(it) }
        assertEquals(7, messages.toSet().size)
        assertEquals("Неверный PIN-код", UvMessages.reject(UvProtocol.REJECT_WRONG_PIN))
        assertEquals("Время сопряжения истекло", UvMessages.reject(UvProtocol.REJECT_TIMED_OUT))
        assertTrue(UvMessages.reject(42).contains("42"))
    }

    @Test
    fun stopReasonsAreExplained() {
        val messages = (0..2).map { UvMessages.stop(it) }
        assertEquals(3, messages.toSet().size)
        assertTrue(UvMessages.stop(9).isNotEmpty())
    }
}
