package com.unrealvision.core.notice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeFilterTest {
    private val filter = NoticeFilter("us")
    private val message = Notice("k1", "mail", "Anna", "See you at six")

    @Test
    fun `a message is shown once`() {
        assertTrue(filter.wants(message, 0))
        assertFalse("posted again with the same words", filter.wants(message, 60_000))
        filter.gone("k1")
        assertTrue("after it was read", filter.wants(message, 61_000))
    }

    @Test
    fun `another line in the same conversation is news, but not every second`() {
        assertTrue(filter.wants(message, 0))
        assertFalse(filter.wants(message.copy(text = "Or at seven"), 1_000))
        assertTrue(filter.wants(message.copy(text = "Or at seven"), 4_000))
    }

    @Test
    fun `what is silent, goes on or merely heads a group stays away`() {
        assertFalse(filter.wants(message.copy(importance = 2), 0))
        assertFalse(filter.wants(message.copy(ongoing = true), 0))
        assertFalse(filter.wants(message.copy(summary = true), 0))
        assertFalse(filter.wants(message.copy(allowed = false), 0))
        assertFalse(filter.wants(message.copy(packageName = "us"), 0))
        assertFalse(filter.wants(message.copy(title = "", text = " "), 0))
    }

    @Test
    fun `a ringing phone is shown although its notification stays, and only once`() {
        val call = message.copy(key = "c", ongoing = true, call = true)
        assertTrue(filter.wants(call, 0))
        assertFalse(filter.wants(call.copy(text = "00:04"), 4_000))
    }
}
