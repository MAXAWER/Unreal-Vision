package com.unrealvision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashNoteTest {
    @Test
    fun `a crash is described with its cause and the places nearest to it`() {
        val text = CrashNote.describe(IllegalStateException("outer", IllegalArgumentException("inner")))
        assertTrue(text.startsWith("java.lang.IllegalStateException: outer\n    com.unrealvision.CrashNoteTest"))
        assertTrue("  из-за java.lang.IllegalArgumentException: inner" in text)
    }

    @Test
    fun `an endless trace stays short`() {
        fun deeper(): Nothing = deeper()
        val text = try {
            deeper()
        } catch (e: StackOverflowError) {
            CrashNote.describe(e)
        }
        assertEquals(15, text.lines().size)
    }
}
