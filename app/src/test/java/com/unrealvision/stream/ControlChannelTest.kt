package com.unrealvision.stream

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.net.SocketTimeoutException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ControlChannelTest {

    private fun channel(input: ByteArray, output: ByteArrayOutputStream = ByteArrayOutputStream()) =
        ControlChannel(ByteArrayInputStream(input), output)

    @Test
    fun plainMessagesAreFramedAndReadBack() {
        val out = ByteArrayOutputStream()
        channel(ByteArray(0), out).write(UvProtocol.PAIR_PROOF, Vectors.hex("pair.proof_phone"))
        assertArrayEquals(Vectors.hex("pair.frame_pair_proof"), out.toByteArray())

        val message = channel(Vectors.hex("pair.frame_pair_challenge")).read()
        assertEquals(UvProtocol.PAIR_CHALLENGE, message.type)
        assertEquals(81, message.payload.size)
    }

    @Test
    fun secureMessagesMatchTheVectorsInBothDirections() {
        val out = ByteArrayOutputStream()
        val phone = channel(Vectors.hex("session.frame_started_counter0"), out)
        phone.startSecure(
            Vectors.hex("session.k_p2h"), SecureChannel.PHONE_TO_HOST,
            Vectors.hex("session.k_h2p"), SecureChannel.HOST_TO_PHONE,
        )
        assertTrue(phone.isSecure)
        phone.write(UvProtocol.START, Vectors.hex("session.start_payload"))
        phone.write(UvProtocol.MOUSE_ABS, UvProtocol.mouseAbs(100, 200))
        assertArrayEquals(
            Vectors.hex("session.frame_start_counter0") + Vectors.hex("session.frame_mouse_abs_counter1"),
            out.toByteArray(),
        )
        val started = phone.read()
        assertEquals(UvProtocol.STARTED, started.type)
        assertArrayEquals(Vectors.hex("session.started_payload"), started.payload)
    }

    @Test
    fun anOversizedOrEmptyLengthIsAProtocolError() {
        for (length in listOf(UvProtocol.MAX_BODY + 1, 0)) {
            val header = LeWriter().u32(length).toByteArray()
            try {
                channel(header + ByteArray(8)).read()
                fail("expected UvProtocolException for length $length")
            } catch (expected: UvProtocolException) {
            }
        }
    }

    @Test
    fun aConnectionClosedInsideAMessageIsAnEndOfStream() {
        val frame = Vectors.hex("pair.frame_pair_challenge")
        try {
            channel(frame.copyOf(frame.size - 3)).read()
            fail("expected EOFException")
        } catch (expected: EOFException) {
        }
    }

    @Test
    fun aReadTimeoutInsideAMessageResumesWhereItStopped() {
        Loopback(phoneTimeoutMillis = 50).use { link ->
            val frame = Vectors.hex("pair.frame_pair_challenge")
            val raw = link.hostSocket.getOutputStream()
            raw.write(frame, 0, 3)
            raw.flush()
            try {
                link.phone.read()
                fail("expected a timeout")
            } catch (expected: SocketTimeoutException) {
            }
            raw.write(frame, 3, 40)
            raw.flush()
            try {
                link.phone.read()
                fail("expected a timeout")
            } catch (expected: SocketTimeoutException) {
            }
            raw.write(frame, 43, frame.size - 43)
            raw.flush()
            val message = link.phone.read()
            assertEquals(UvProtocol.PAIR_CHALLENGE, message.type)
            assertArrayEquals(frame.copyOfRange(5, frame.size), message.payload)
        }
    }
}
