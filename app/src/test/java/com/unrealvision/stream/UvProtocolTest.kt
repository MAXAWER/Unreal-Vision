package com.unrealvision.stream

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class UvProtocolTest {

    private val deviceId = Vectors.hex("pair.device_id")
    private val hostId = hexBytes("101112131415161718191a1b1c1d1e1f")

    /** Splits a plain framed message into (type, payload) after checking its length prefix. */
    private fun unframe(frame: ByteArray): Pair<Int, ByteArray> {
        val length = (frame[0].toInt() and 0xFF) or ((frame[1].toInt() and 0xFF) shl 8) or
            ((frame[2].toInt() and 0xFF) shl 16) or ((frame[3].toInt() and 0xFF) shl 24)
        assertEquals(frame.size - 4, length)
        return Pair(frame[4].toInt() and 0xFF, frame.copyOfRange(5, frame.size))
    }

    // Discovery

    @Test
    fun discoveryRequestMatchesVector() {
        assertArrayEquals(Vectors.hex("discovery_request"), UvProtocol.discoveryRequest())
    }

    @Test
    fun discoveryReplyIsParsedIntoHostInfo() {
        val packet = Vectors.hex("discovery_reply")
        val host = UvProtocol.parseDiscoveryReply(packet, packet.size, "192.168.1.20")!!

        assertEquals("101112131415161718191a1b1c1d1e1f", host.id)
        assertEquals("DESKTOP-TEST", host.name)
        assertEquals("192.168.1.20", host.address)
        assertEquals(49501, host.controlPort)
        assertTrue(host.hasSteamVr)
        assertTrue(host.hasVirtualDisplay)
        assertFalse(host.isService)
    }

    @Test
    fun discoveryReplyEncodingMatchesVector() {
        val reply = UvProtocol.discoveryReply(0b011, 49501, hostId, "DESKTOP-TEST")
        assertArrayEquals(Vectors.hex("discovery_reply"), reply)
    }

    @Test
    fun discoveryReplyRejectsForeignAndTruncatedPackets() {
        val packet = Vectors.hex("discovery_reply")
        assertNull(UvProtocol.parseDiscoveryReply(packet, packet.size - 1, "10.0.0.1"))
        assertNull(UvProtocol.parseDiscoveryReply(packet, 20, "10.0.0.1"))
        val request = Vectors.hex("discovery_request")
        assertNull(UvProtocol.parseDiscoveryReply(request, request.size, "10.0.0.1"))
        val otherVersion = packet.copyOf().also { it[4] = 2 }
        assertNull(UvProtocol.parseDiscoveryReply(otherVersion, otherVersion.size, "10.0.0.1"))
    }

    // Pairing frames

    @Test
    fun pairRequestFrameMatchesVector() {
        val payload = UvProtocol.PairRequest(
            deviceId, Vectors.hex("pair.phone_public"), Vectors.hex("pair.nonce_phone"), "ROG Phone 8",
        ).encode()
        assertArrayEquals(Vectors.hex("pair.frame_pair_request"), UvProtocol.frame(UvProtocol.PAIR_REQUEST, payload))
    }

    @Test
    fun pairRequestDecodesBack() {
        val (type, payload) = unframe(Vectors.hex("pair.frame_pair_request"))
        assertEquals(UvProtocol.PAIR_REQUEST, type)
        val request = UvProtocol.PairRequest.decode(payload)
        assertArrayEquals(deviceId, request.deviceId)
        assertArrayEquals(Vectors.hex("pair.phone_public"), request.publicKey)
        assertArrayEquals(Vectors.hex("pair.nonce_phone"), request.nonce)
        assertEquals("ROG Phone 8", request.deviceName)
    }

    @Test
    fun pairChallengeFrameDecodes() {
        val (type, payload) = unframe(Vectors.hex("pair.frame_pair_challenge"))
        assertEquals(UvProtocol.PAIR_CHALLENGE, type)
        val challenge = UvProtocol.PairChallenge.decode(payload)
        assertArrayEquals(Vectors.hex("pair.host_public"), challenge.publicKey)
        assertArrayEquals(Vectors.hex("pair.nonce_host"), challenge.nonce)
        assertArrayEquals(Vectors.hex("pair.frame_pair_challenge"), UvProtocol.frame(type, challenge.encode()))
    }

    @Test
    fun pairProofFrameMatchesVector() {
        val frame = UvProtocol.frame(UvProtocol.PAIR_PROOF, Vectors.hex("pair.proof_phone"))
        assertArrayEquals(Vectors.hex("pair.frame_pair_proof"), frame)
    }

    @Test
    fun pairAcceptFrameDecodes() {
        val (type, payload) = unframe(Vectors.hex("pair.frame_pair_accept"))
        assertEquals(UvProtocol.PAIR_ACCEPT, type)
        val accept = UvProtocol.PairAccept.decode(payload)
        assertArrayEquals(Vectors.hex("pair.proof_host"), accept.proof)
        assertArrayEquals(hostId, accept.hostId)
        assertArrayEquals(Vectors.hex("pair.sealed_secret"), accept.sealedSecret)
        assertArrayEquals(Vectors.hex("pair.frame_pair_accept"), UvProtocol.frame(type, accept.encode()))
    }

    @Test
    fun rejectCarriesItsReason() {
        val frame = UvProtocol.frame(UvProtocol.REJECT, UvProtocol.reject(UvProtocol.REJECT_TIMED_OUT))
        val (type, payload) = unframe(frame)
        assertEquals(UvProtocol.REJECT, type)
        assertEquals(3, UvProtocol.rejectReason(payload))
    }

    @Test
    fun truncatedPayloadIsAProtocolError() {
        val payload = Vectors.hex("pair.frame_pair_challenge").copyOfRange(5, 60)
        try {
            UvProtocol.PairChallenge.decode(payload)
            fail("expected UvProtocolException")
        } catch (expected: UvProtocolException) {
        }
    }

    // Session frames

    @Test
    fun helloFrameMatchesVector() {
        val payload = UvProtocol.Hello(deviceId, Vectors.hex("session.nonce_phone")).encode()
        assertArrayEquals(Vectors.hex("session.frame_hello"), UvProtocol.frame(UvProtocol.HELLO, payload))
        val hello = UvProtocol.Hello.decode(payload)
        assertEquals(1, hello.version)
        assertArrayEquals(deviceId, hello.deviceId)
    }

    @Test
    fun challengeProofAndWelcomeFramesMatchVectors() {
        val (type, payload) = unframe(Vectors.hex("session.frame_challenge"))
        assertEquals(UvProtocol.CHALLENGE, type)
        assertArrayEquals(Vectors.hex("session.nonce_host"), UvProtocol.bytes(payload, 16))

        assertArrayEquals(
            Vectors.hex("session.frame_proof"),
            UvProtocol.frame(UvProtocol.PROOF, Vectors.hex("session.proof_phone")),
        )
        val (welcomeType, welcome) = unframe(Vectors.hex("session.frame_welcome"))
        assertEquals(UvProtocol.WELCOME, welcomeType)
        assertArrayEquals(Vectors.hex("session.proof_host"), UvProtocol.bytes(welcome, 32))
    }

    @Test
    fun startPayloadMatchesVector() {
        val start = UvProtocol.Start(
            kind = UvProtocol.KIND_DESKTOP, udpPort = 50000, width = 1920, height = 1080, fps = 120,
            bitrateKbps = 40000, codecs = UvProtocol.CODECS_H264 or UvProtocol.CODECS_HEVC,
            flags = UvProtocol.START_AUDIO, display = UvProtocol.DISPLAY_VIRTUAL, monitor = 0,
        )
        assertArrayEquals(Vectors.hex("session.start_payload"), start.encode())
        assertEquals(start, UvProtocol.Start.decode(start.encode()))
    }

    @Test
    fun startedPayloadDecodesFromVector() {
        val started = UvProtocol.Started.decode(Vectors.hex("session.started_payload"))
        assertEquals(0xC0FFEE01.toInt(), started.sessionId)
        assertEquals(1920, started.width)
        assertEquals(1080, started.height)
        assertEquals(120, started.fps)
        assertEquals(UvProtocol.CODEC_HEVC, started.codec)
        assertEquals(49502, started.poseUdpPort)
        assertTrue(started.audio)
        assertArrayEquals(Vectors.hex("session.started_payload"), started.encode())
    }

    @Test
    fun stopAndErrorDecode() {
        assertEquals(UvProtocol.STOP_REPLACED, UvProtocol.stopReason(UvProtocol.stop(UvProtocol.STOP_REPLACED)))
        val error = UvProtocol.HostError(7, "Не удалось захватить экран")
        val decoded = UvProtocol.HostError.decode(error.encode())
        assertEquals(error, decoded)
        assertEquals(7, error.encode()[0].toInt())
    }

    // Input, phone -> host

    @Test
    fun mouseMessagesHaveTheDocumentedLayout() {
        assertArrayEquals(hexBytes("6400c800"), UvProtocol.mouseAbs(100, 200))
        assertArrayEquals(hexBytes("fbff4600"), UvProtocol.mouseRel(-5, 70))
        // Relative motion is clamped to the i16 range, absolute positions to u16.
        assertArrayEquals(hexBytes("ff7f0080"), UvProtocol.mouseRel(100000, -100000))
        assertArrayEquals(hexBytes("0000ffff"), UvProtocol.mouseAbs(-3, 70000))
        assertArrayEquals(hexBytes("0201"), UvProtocol.mouseButton(UvProtocol.BUTTON_RIGHT, true))
        assertArrayEquals(hexBytes("0100"), UvProtocol.mouseButton(UvProtocol.BUTTON_LEFT, false))
        assertArrayEquals(hexBytes("88ff7800"), UvProtocol.wheel(-120, 120))
    }

    @Test
    fun keyTextPingStatsAndBitrateLayouts() {
        assertArrayEquals(hexBytes("2600000003"), UvProtocol.key(0x26, 0, UvProtocol.KEY_DOWN or UvProtocol.KEY_EXTENDED))
        assertArrayEquals("Привет".toByteArray(Charsets.UTF_8), UvProtocol.text("Привет"))
        assertArrayEquals(hexBytes("0807060504030201"), UvProtocol.ping(0x0102030405060708L))
        assertEquals(0x0102030405060708L, UvProtocol.pingNanos(UvProtocol.ping(0x0102030405060708L)))
        val stats = UvProtocol.stats(
            framesShown = 1, framesLost = 2, packetsRecovered = 3, decodeMicros = 4, latencyMicros = 0x01020304,
        )
        assertArrayEquals(hexBytes("0100000002000000030000000400000004030201"), stats)
        assertArrayEquals(hexBytes("409c0000"), UvProtocol.bitrate(40000))
    }

    // Host -> phone

    @Test
    fun cursorMessagesDecode() {
        val pixels = ByteArray(2 * 3 * 4) { it.toByte() }
        val shape = UvProtocol.CursorShape(2, 3, 1, 0, pixels)
        val decoded = UvProtocol.CursorShape.decode(shape.encode())
        assertEquals(2, decoded.width)
        assertEquals(3, decoded.height)
        assertEquals(1, decoded.hotX)
        assertEquals(0, decoded.hotY)
        assertArrayEquals(pixels, decoded.pixels)

        val pos = UvProtocol.CursorPos.decode(hexBytes("f6ff140001"))
        assertEquals(UvProtocol.CursorPos(-10, 20, true), pos)
        assertArrayEquals(hexBytes("f6ff140001"), pos.encode())
    }

    @Test
    fun cursorShapeWithTooFewPixelsIsRejected() {
        val shape = UvProtocol.CursorShape(4, 4, 0, 0, ByteArray(4 * 4 * 4)).encode()
        try {
            UvProtocol.CursorShape.decode(shape.copyOf(shape.size - 1))
            fail("expected UvProtocolException")
        } catch (expected: UvProtocolException) {
        }
    }

    @Test
    fun displayChangedPongAndHostStatsDecode() {
        val changed = UvProtocol.DisplayChanged(2560, 1440, 144, UvProtocol.CODEC_H264)
        assertArrayEquals(hexBytes("000aa005900001"), changed.encode())
        assertEquals(changed, UvProtocol.DisplayChanged.decode(changed.encode()))

        val pong = UvProtocol.Pong(123456789012L, 0x1122334455667788L)
        assertEquals(pong, UvProtocol.Pong.decode(pong.encode()))
        assertEquals(16, pong.encode().size)

        val stats = UvProtocol.HostStats(4200, 120, 39000)
        assertEquals(stats, UvProtocol.HostStats.decode(stats.encode()))
        assertEquals(12, stats.encode().size)
    }
}

class CursorPixelsTest {
    @Test
    fun bgraBecomesArgb() {
        val shape = UvProtocol.CursorShape(2, 1, 0, 0, hexBytes("102030807f7f7fff"))
        assertArrayEquals(intArrayOf(0x80302010.toInt(), 0xFF7F7F7F.toInt()), shape.argb())
    }
}
