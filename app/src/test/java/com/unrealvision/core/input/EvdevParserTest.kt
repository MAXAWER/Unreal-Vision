package com.unrealvision.core.input

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class EvdevParserTest {
    private val bytes = ByteBuffer.allocate(24 * 16).order(ByteOrder.LITTLE_ENDIAN)
    private val seen = ArrayList<String>()
    private val sink = object : EvdevParser.Sink {
        override fun onFrame(timeNanos: Long, ids: IntArray, values: IntArray, count: Int) {
            seen += "$timeNanos " + (0 until count).joinToString { "${ids[it].toString(16)}=${values[it]}" }
        }

        override fun onDropped() {
            seen += "dropped"
        }
    }

    private fun event(type: Int, code: Int, value: Int, micros: Long = 0) {
        bytes.putLong(1).putLong(micros).putShort(type.toShort()).putShort(code.toShort()).putInt(value)
    }

    @Test
    fun `everything up to a report is one frame`() {
        event(Ev.REL, Ev.REL_X, 5, 10)
        event(Ev.REL, Ev.REL_Y, -3, 10)
        event(Ev.SYN, Ev.SYN_REPORT, 0, 10)
        event(Ev.KEY, Ev.BTN_LEFT, 0, 20)
        event(Ev.SYN, Ev.SYN_REPORT, 0, 20)
        EvdevParser().feed(bytes.array(), bytes.position(), sink)
        assertEquals(listOf("1000010000 20000=5, 20001=-3", "1000020000 10110=0"), seen)
    }

    @Test
    fun `after a loss everything up to the next report is left out`() {
        event(Ev.KEY, Ev.BTN_LEFT, 1)
        event(Ev.SYN, Ev.SYN_DROPPED, 0)
        event(Ev.REL, Ev.REL_X, 9)
        event(Ev.SYN, Ev.SYN_REPORT, 0)
        event(Ev.REL, Ev.REL_X, 1)
        event(Ev.SYN, Ev.SYN_REPORT, 0)
        EvdevParser().feed(bytes.array(), bytes.position(), sink)
        assertEquals(listOf("dropped", "1000000000 20000=1"), seen)
    }

    @Test
    fun `a frame may arrive in two pieces`() {
        event(Ev.REL, Ev.REL_X, 5)
        event(Ev.SYN, Ev.SYN_REPORT, 0)
        val parser = EvdevParser()
        parser.feed(bytes.array(), 24, sink)
        assertEquals(emptyList<String>(), seen)
        parser.feed(bytes.array().copyOfRange(24, 48), 24, sink)
        assertEquals(listOf("1000000000 20000=5"), seen)
    }
}
