package com.unrealvision.stream

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class SessionHandshakeTest {

    private val deviceId = ByteArray(16) { (0xA0 + it).toByte() }
    private val secret = ByteArray(32) { 0x5A }
    private val start = UvProtocol.Start(
        UvProtocol.KIND_DESKTOP, 50000, 1920, 1080, 120, 40000, 3, UvProtocol.START_AUDIO, UvProtocol.DISPLAY_VIRTUAL, 0,
    )
    private val started = UvProtocol.Started(0xC0FFEE01.toInt(), 1920, 1080, 120, UvProtocol.CODEC_HEVC, 49502, 1)

    /** The host's side up to WELCOME; returns the nonces (phone, host). */
    private fun hostHello(host: ControlChannel, welcome: ((ByteArray, ByteArray) -> ByteArray)? = null): Pair<ByteArray, ByteArray> {
        val hello = host.read()
        check(hello.type == UvProtocol.HELLO)
        val h = UvProtocol.Hello.decode(hello.payload)
        assertArrayEquals(deviceId, h.deviceId)
        assertEquals(1, h.version)
        val nonceH = UvCrypto.randomBytes(16)
        host.write(UvProtocol.CHALLENGE, nonceH)
        val proof = host.read()
        check(proof.type == UvProtocol.PROOF)
        assertArrayEquals(UvSession.proofPhone(secret, deviceId, h.nonce, nonceH), proof.payload)
        val answer = welcome?.invoke(h.nonce, nonceH) ?: UvSession.proofHost(secret, nonceH, h.nonce)
        host.write(UvProtocol.WELCOME, answer)
        host.startSecure(
            UvSession.keyH2p(secret, h.nonce, nonceH), SecureChannel.HOST_TO_PHONE,
            UvSession.keyP2h(secret, h.nonce, nonceH), SecureChannel.PHONE_TO_HOST,
        )
        return Pair(h.nonce, nonceH)
    }

    private fun expectFailure(message: String, reason: Int = 0, script: (ControlChannel) -> Unit) {
        Loopback(phoneTimeoutMillis = 5000).use { link ->
            link.host(script)
            try {
                SessionHandshake.run(link.phone, deviceId, secret, start)
                fail("expected UvLinkException")
            } catch (e: UvLinkException) {
                assertEquals(message, e.userMessage)
                assertEquals(reason, e.rejectReason)
            }
            link.join()
        }
    }

    @Test
    fun aPairedPhoneGetsItsStreamAndBothDirectionsAreSealed() {
        Loopback(phoneTimeoutMillis = 5000).use { link ->
            link.host { host ->
                hostHello(host)
                val message = host.read()
                assertEquals(UvProtocol.START, message.type)
                assertEquals(start, UvProtocol.Start.decode(message.payload))
                // Something the host sends before STARTED is kept for later.
                host.write(UvProtocol.CURSOR_POS, UvProtocol.CursorPos(5, 6, true).encode())
                host.write(UvProtocol.STARTED, started.encode())
                val mouse = host.read()
                assertEquals(UvProtocol.MOUSE_ABS, mouse.type)
                assertArrayEquals(UvProtocol.mouseAbs(100, 200), mouse.payload)
            }
            val result = SessionHandshake.run(link.phone, deviceId, secret, start)
            assertEquals(started, result.started)
            assertEquals(listOf(UvProtocol.CURSOR_POS), result.pending.map { it.type })
            link.phone.write(UvProtocol.MOUSE_ABS, UvProtocol.mouseAbs(100, 200))
            link.join()
        }
    }

    @Test
    fun anUnknownPhoneIsToldToPairAgain() {
        expectFailure(UvMessages.reject(UvProtocol.REJECT_UNKNOWN_DEVICE), UvProtocol.REJECT_UNKNOWN_DEVICE) { host ->
            host.read()
            host.write(UvProtocol.REJECT, UvProtocol.reject(UvProtocol.REJECT_UNKNOWN_DEVICE))
        }
    }

    @Test
    fun aHostThatCannotProveTheSecretIsRefused() {
        expectFailure(UvMessages.HOST_NOT_AUTHENTIC) { host ->
            hostHello(host) { _, _ -> ByteArray(32) }
        }
    }

    @Test
    fun anErrorFromTheHostIsShownToTheUser() {
        expectFailure("Не удалось подключить виртуальный монитор") { host ->
            hostHello(host)
            host.read()
            host.write(UvProtocol.ERROR, UvProtocol.HostError(3, "Не удалось подключить виртуальный монитор").encode())
        }
    }

    @Test
    fun aStopInsteadOfStartedNamesItsReason() {
        expectFailure(UvMessages.stop(UvProtocol.STOP_REPLACED)) { host ->
            hostHello(host)
            host.read()
            host.write(UvProtocol.STOP, UvProtocol.stop(UvProtocol.STOP_REPLACED))
        }
    }
}
