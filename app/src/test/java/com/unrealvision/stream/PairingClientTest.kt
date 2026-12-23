package com.unrealvision.stream

import java.util.Collections
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingClientTest {

    private val deviceId = ByteArray(16) { (0xA0 + it).toByte() }

    /** Records callbacks; [pins] are typed one by one each time a PIN is asked for. */
    private class Recorder(private val pins: List<String>) : PairingClient.Listener {
        lateinit var client: PairingClient
        val asked: MutableList<String?> = Collections.synchronizedList(ArrayList())
        var pairedId: String? = null
        var secret: ByteArray? = null
        var failure: String? = null

        override fun onPinNeeded(message: String?) {
            asked.add(message)
            pins.getOrNull(asked.size - 1)?.let { assertTrue(client.submitPin(it)) }
        }

        override fun onPaired(hostId: String, secret: ByteArray) {
            pairedId = hostId
            this.secret = secret
        }

        override fun onFailed(message: String) {
            failure = message
        }
    }

    private fun pair(
        pins: List<String>,
        answerTimeoutMillis: Long = 3000,
        totalTimeoutMillis: Long = 10_000,
        hostScript: (FakePairingHost) -> Unit,
    ): Recorder {
        Loopback().use { link ->
            val recorder = Recorder(pins)
            val client = PairingClient(link.phone, deviceId, "ROG Phone 8", recorder, answerTimeoutMillis, totalTimeoutMillis)
            recorder.client = client
            link.host { hostScript(FakePairingHost(it)) }
            client.run()
            link.join()
            return recorder
        }
    }

    @Test
    fun theRightPinPairsAndHandsOverTheSecret() {
        val result = pair(listOf("123456")) { host ->
            val request = host.readRequest()
            assertArrayEquals(deviceId, request.deviceId)
            assertEquals("ROG Phone 8", request.deviceName)
            host.sendChallenge()
            assertTrue(host.readProof())
            host.accept()
        }
        assertNull(result.failure)
        assertEquals("101112131415161718191a1b1c1d1e1f", result.pairedId)
        assertArrayEquals(ByteArray(32) { 0x5A }, result.secret)
        assertEquals(listOf<String?>(null), result.asked)
    }

    @Test
    fun aWrongPinCanBeCorrectedAfterTheHostRejectsIt() {
        val result = pair(listOf("000000", "123456")) { host ->
            host.readRequest()
            host.sendChallenge()
            assertFalse(host.readProof())
            host.reject(UvProtocol.REJECT_WRONG_PIN)
            assertTrue(host.readProof())
            host.accept()
        }
        assertEquals(listOf(null, UvMessages.WRONG_PIN), result.asked)
        assertArrayEquals(ByteArray(32) { 0x5A }, result.secret)
    }

    @Test
    fun aHostThatSilentlyWaitsForAnotherTryIsTakenAsAWrongPin() {
        val result = pair(listOf("000000", "123456"), answerTimeoutMillis = 300) { host ->
            host.readRequest()
            host.sendChallenge()
            assertFalse(host.readProof())
            assertTrue(host.readProof())
            host.accept()
        }
        assertEquals(listOf(null, UvMessages.WRONG_PIN), result.asked)
        assertEquals("101112131415161718191a1b1c1d1e1f", result.pairedId)
    }

    @Test
    fun aTimeoutOnThePcFailsWithItsReasonAndPairsNothing() {
        val result = pair(emptyList()) { host ->
            host.readRequest()
            host.sendChallenge()
            host.reject(UvProtocol.REJECT_TIMED_OUT)
        }
        assertEquals(UvMessages.reject(UvProtocol.REJECT_TIMED_OUT), result.failure)
        assertNull(result.pairedId)
        assertNull(result.secret)
    }

    @Test
    fun theThirdWrongPinEndsTheAttempt() {
        val result = pair(listOf("000000")) { host ->
            host.readRequest()
            host.sendChallenge()
            assertFalse(host.readProof())
            host.reject(UvProtocol.REJECT_WRONG_PIN)
        }
        // The host closes after its REJECT; the phone has no attempt left on this connection.
        assertEquals(UvMessages.WRONG_PIN_FINAL, result.failure)
        assertNull(result.secret)
    }

    @Test
    fun aHostThatClosesTheConnectionAbortsPairing() {
        val result = pair(emptyList()) { host ->
            host.readRequest()
            host.sendChallenge()
        }
        assertEquals(UvMessages.PAIRING_ABORTED, result.failure)
    }

    @Test
    fun aHostProofForAnotherPinIsRefused() {
        val result = pair(listOf("123456")) { host ->
            host.readRequest()
            host.sendChallenge()
            host.readProof()
            host.accept(proof = ByteArray(32))
        }
        assertEquals(UvMessages.HOST_NOT_AUTHENTIC, result.failure)
        assertNull(result.secret)
    }

    @Test
    fun theWholeAttemptHasADeadline() {
        val result = pair(emptyList(), totalTimeoutMillis = 300) { host ->
            host.readRequest()
            host.sendChallenge()
            Thread.sleep(600)
        }
        assertEquals(UvMessages.reject(UvProtocol.REJECT_TIMED_OUT), result.failure)
    }

    @Test
    fun malformedPinsAreNotSent() {
        Loopback().use { link ->
            val client = PairingClient(link.phone, deviceId, "phone", Recorder(emptyList()))
            assertFalse(client.submitPin("12345"))
            assertFalse(client.submitPin("123456")) // no challenge yet
        }
    }
}
