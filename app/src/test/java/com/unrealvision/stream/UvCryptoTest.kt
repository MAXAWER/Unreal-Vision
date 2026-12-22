package com.unrealvision.stream

import java.math.BigInteger
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.spec.ECPrivateKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class UvCryptoTest {

    private fun privateKey(scalarHex: String): PrivateKey =
        KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(scalarHex, 16), P256.params))

    private fun expectProtocolError(block: () -> Unit) {
        try {
            block()
            fail("expected UvProtocolException")
        } catch (expected: UvProtocolException) {
        }
    }

    /** The body of a framed message: everything after the u32 length. */
    private fun body(frame: ByteArray): ByteArray = frame.copyOfRange(4, frame.size)

    @Test
    fun hkdfMatchesRfc5869FirstTestCase() {
        val okm = UvCrypto.hkdf(
            ikm = ByteArray(22) { 0x0b },
            salt = hexBytes("000102030405060708090a0b0c"),
            info = hexBytes("f0f1f2f3f4f5f6f7f8f9"),
            length = 42,
        )
        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
            okm.hex(),
        )
    }

    @Test
    fun ecdhOfTheFixedScalarsGivesTheVectorSecret() {
        val phone = privateKey(Vectors.string("pair.phone_private_scalar"))
        val host = privateKey(Vectors.string("pair.host_private_scalar"))

        assertArrayEquals(Vectors.hex("pair.ecdh_shared_x"), P256.ecdh(phone, Vectors.hex("pair.host_public")))
        assertArrayEquals(Vectors.hex("pair.ecdh_shared_x"), P256.ecdh(host, Vectors.hex("pair.phone_public")))
    }

    @Test
    fun generatedKeysAreUncompressedPointsThatAgree() {
        val a = P256.generate()
        val b = P256.generate()
        val pubA = P256.publicBytes(a)
        val pubB = P256.publicBytes(b)

        assertEquals(65, pubA.size)
        assertEquals(4, pubA[0].toInt())
        assertArrayEquals(P256.ecdh(a.private, pubB), P256.ecdh(b.private, pubA))
        assertEquals(32, P256.ecdh(a.private, pubB).size)
    }

    @Test
    fun ecdhRejectsAPointThatIsNotOnTheCurve() {
        val phone = privateKey(Vectors.string("pair.phone_private_scalar"))
        val bad = Vectors.hex("pair.host_public").also { it[64] = (it[64] + 1).toByte() }
        expectProtocolError { P256.ecdh(phone, bad) }
        val compressed = Vectors.hex("pair.host_public").copyOf(33).also { it[0] = 2 }
        expectProtocolError { P256.ecdh(phone, compressed) }
    }

    @Test
    fun pairingValuesMatchVectors() {
        val kPair = UvPairing.kPair(
            Vectors.hex("pair.ecdh_shared_x"), Vectors.hex("pair.nonce_phone"), Vectors.hex("pair.nonce_host"),
            Vectors.string("pair.pin"),
        )
        assertArrayEquals(Vectors.hex("pair.k_pair"), kPair)
        val pubP = Vectors.hex("pair.phone_public")
        val pubH = Vectors.hex("pair.host_public")
        assertArrayEquals(Vectors.hex("pair.proof_phone"), UvPairing.proofPhone(kPair, pubP, pubH))
        assertArrayEquals(Vectors.hex("pair.proof_host"), UvPairing.proofHost(kPair, pubH, pubP))
        assertArrayEquals(Vectors.hex("pair.secret"), UvPairing.openSealedSecret(kPair, Vectors.hex("pair.sealed_secret")))
        assertArrayEquals(Vectors.hex("pair.sealed_secret"), UvPairing.sealSecret(kPair, Vectors.hex("pair.secret")))
    }

    @Test
    fun aWrongPinCannotOpenTheSealedSecret() {
        val kPair = UvPairing.kPair(
            Vectors.hex("pair.ecdh_shared_x"), Vectors.hex("pair.nonce_phone"), Vectors.hex("pair.nonce_host"), "123457",
        )
        expectProtocolError { UvPairing.openSealedSecret(kPair, Vectors.hex("pair.sealed_secret")) }
    }

    @Test
    fun pinMustBeSixAsciiDigits() {
        assertTrue(UvPairing.isValidPin("012345"))
        assertFalse(UvPairing.isValidPin("12345"))
        assertFalse(UvPairing.isValidPin("1234567"))
        assertFalse(UvPairing.isValidPin("12a456"))
        assertFalse(UvPairing.isValidPin("١٢٣٤٥٦"))
    }

    @Test
    fun sessionProofsAndKeysMatchVectors() {
        val secret = Vectors.hex("pair.secret")
        val deviceId = Vectors.hex("pair.device_id")
        val nonceP = Vectors.hex("session.nonce_phone")
        val nonceH = Vectors.hex("session.nonce_host")

        assertArrayEquals(Vectors.hex("session.proof_phone"), UvSession.proofPhone(secret, deviceId, nonceP, nonceH))
        assertArrayEquals(Vectors.hex("session.proof_host"), UvSession.proofHost(secret, nonceH, nonceP))
        assertArrayEquals(Vectors.hex("session.k_p2h"), UvSession.keyP2h(secret, nonceP, nonceH))
        assertArrayEquals(Vectors.hex("session.k_h2p"), UvSession.keyH2p(secret, nonceP, nonceH))
    }

    @Test
    fun sealedFramesMatchVectors() {
        val phoneOut = SecureChannel(Vectors.hex("session.k_p2h"), SecureChannel.PHONE_TO_HOST)
        assertArrayEquals(
            Vectors.hex("session.frame_start_counter0"),
            phoneOut.seal(UvProtocol.START, Vectors.hex("session.start_payload")),
        )
        assertArrayEquals(
            Vectors.hex("session.frame_mouse_abs_counter1"),
            phoneOut.seal(UvProtocol.MOUSE_ABS, UvProtocol.mouseAbs(100, 200)),
        )
        val hostOut = SecureChannel(Vectors.hex("session.k_h2p"), SecureChannel.HOST_TO_PHONE)
        assertArrayEquals(
            Vectors.hex("session.frame_started_counter0"),
            hostOut.seal(UvProtocol.STARTED, Vectors.hex("session.started_payload")),
        )
    }

    @Test
    fun openedFramesGiveTypeAndPayloadInOrder() {
        val phoneIn = SecureChannel(Vectors.hex("session.k_h2p"), SecureChannel.HOST_TO_PHONE)
        val (type, payload) = phoneIn.open(body(Vectors.hex("session.frame_started_counter0")))
        assertEquals(UvProtocol.STARTED, type)
        assertArrayEquals(Vectors.hex("session.started_payload"), payload)

        val hostIn = SecureChannel(Vectors.hex("session.k_p2h"), SecureChannel.PHONE_TO_HOST)
        assertEquals(UvProtocol.START, hostIn.open(body(Vectors.hex("session.frame_start_counter0"))).first)
        val (mouseType, mouse) = hostIn.open(body(Vectors.hex("session.frame_mouse_abs_counter1")))
        assertEquals(UvProtocol.MOUSE_ABS, mouseType)
        assertArrayEquals(UvProtocol.mouseAbs(100, 200), mouse)
    }

    @Test
    fun aTamperedTagIsRejected() {
        val hostIn = SecureChannel(Vectors.hex("session.k_p2h"), SecureChannel.PHONE_TO_HOST)
        val tampered = body(Vectors.hex("session.frame_start_counter0")).also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        expectProtocolError { hostIn.open(tampered) }
    }

    @Test
    fun aSkippedCounterIsRejected() {
        val hostIn = SecureChannel(Vectors.hex("session.k_p2h"), SecureChannel.PHONE_TO_HOST)
        expectProtocolError { hostIn.open(body(Vectors.hex("session.frame_mouse_abs_counter1"))) }
    }

    @Test
    fun aReplayedCounterIsRejected() {
        val hostIn = SecureChannel(Vectors.hex("session.k_p2h"), SecureChannel.PHONE_TO_HOST)
        val start = body(Vectors.hex("session.frame_start_counter0"))
        hostIn.open(start)
        expectProtocolError { hostIn.open(start) }
    }

    @Test
    fun theWrongDirectionKeyCannotOpenAFrame() {
        val wrong = SecureChannel(Vectors.hex("session.k_p2h"), SecureChannel.HOST_TO_PHONE)
        expectProtocolError { wrong.open(body(Vectors.hex("session.frame_start_counter0"))) }
    }
}
