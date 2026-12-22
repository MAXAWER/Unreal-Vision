package com.unrealvision.stream

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PosePacketTest {

    private val session = 0xC0FFEE01.toInt()
    private val half = (PI / 4)

    @Test
    fun encodingMatchesTheVector() {
        val packet = PosePacket.encode(
            session, 987654321L,
            0f, sin(half).toFloat(), 0f, cos(half).toFloat(),
            0f, 0.5f, 0f,
        )
        assertArrayEquals(Vectors.hex("pose_packet"), packet)
        assertEquals(PosePacket.SIZE, packet.size)
    }

    @Test
    fun anInvalidPoseClearsTheValidFlag() {
        val packet = PosePacket.encode(session, 1L, 0f, 0f, 0f, 1f, 0f, 0f, 0f, valid = false)
        assertEquals(0x50, packet[0].toInt())
        assertEquals(0, packet[1].toInt())
    }
}
