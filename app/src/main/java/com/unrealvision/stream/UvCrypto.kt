package com.unrealvision.stream

import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The primitives UVLink is built from: HMAC-SHA256, HKDF-SHA256 and AES-256-GCM. */
object UvCrypto {
    private const val HMAC = "HmacSHA256"
    private const val GCM = "AES/GCM/NoPadding"
    const val TAG_BITS = 128
    const val TAG_SIZE = TAG_BITS / 8

    private val random = SecureRandom()

    /** HMAC-SHA256 of the concatenation of [parts]. */
    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC)
        // An empty key is all zero bytes in HMAC, but Java refuses an empty SecretKeySpec.
        mac.init(SecretKeySpec(if (key.isEmpty()) ByteArray(32) else key, HMAC))
        for (part in parts) mac.update(part)
        return mac.doFinal()
    }

    /** HKDF-SHA256 (RFC 5869): extract with [salt], expand with [info] to [length] bytes. */
    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int = 32): ByteArray {
        require(length in 1..255 * 32)
        val prk = hmac(salt, ikm)
        val out = ByteArray(length)
        var block = ByteArray(0)
        var filled = 0
        var counter = 1
        while (filled < length) {
            block = hmac(prk, block, info, byteArrayOf(counter.toByte()))
            val n = minOf(block.size, length - filled)
            block.copyInto(out, filled, 0, n)
            filled += n
            counter++
        }
        return out
    }

    fun randomBytes(count: Int): ByteArray = ByteArray(count).also { random.nextBytes(it) }

    /** Compares two MACs without leaking where they differ. */
    fun sameBytes(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    /** AES-256-GCM encryption: ciphertext followed by the 16 byte tag. */
    fun seal(key: ByteArray, nonce: ByteArray, plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(GCM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        return cipher.doFinal(plaintext)
    }

    /** Opens [seal]'s output; a wrong key or a changed byte is a [UvProtocolException]. */
    fun open(key: ByteArray, nonce: ByteArray, sealed: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(GCM)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        return try {
            cipher.doFinal(sealed)
        } catch (e: GeneralSecurityException) {
            throw UvProtocolException("authentication failed")
        }
    }

    internal fun ascii(text: String): ByteArray = text.toByteArray(Charsets.US_ASCII)
}

/**
 * One direction of a secure-phase connection. Messages are numbered from 0; the nonce is the
 * 4 byte direction label followed by the counter. A channel either only seals (sending side) or
 * only opens (receiving side), and is not thread-safe: the caller serialises sealing with writing
 * so that counters reach the wire in order.
 */
class SecureChannel(key: ByteArray, direction: String) {
    private val keySpec = SecretKeySpec(key.copyOf(), "AES")
    private val label = UvCrypto.ascii(direction)
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")

    /** The number of the next message to seal or open. */
    var counter: Long = 0
        private set

    init {
        require(key.size == 32) { "AES-256 key expected" }
        require(label.size == 4) { "direction label is 4 bytes" }
    }

    /** Seals `type, payload` into a complete framed message: `u32 length, u64 counter, ciphertext, tag`. */
    fun seal(type: Int, payload: ByteArray): ByteArray {
        val plain = ByteArray(1 + payload.size)
        plain[0] = type.toByte()
        payload.copyInto(plain, 1)
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(UvCrypto.TAG_BITS, nonce(counter)))
        val sealed = cipher.doFinal(plain)
        val frame = LeWriter(4 + 8 + sealed.size).u32(8 + sealed.size).u64(counter).bytes(sealed).toByteArray()
        counter++
        return frame
    }

    /**
     * Opens a message body (without its length prefix) and returns its type and payload. A counter
     * that is not exactly the next one, or a bad tag, is a [UvProtocolException].
     */
    fun open(body: ByteArray, offset: Int = 0, length: Int = body.size - offset): Pair<Int, ByteArray> {
        if (length < 8 + 1 + UvCrypto.TAG_SIZE) throw UvProtocolException("secure message too short")
        val received = LeReader.getU64(body, offset)
        if (received != counter) throw UvProtocolException("message $received out of order, expected $counter")
        cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(UvCrypto.TAG_BITS, nonce(received)))
        val plain = try {
            cipher.doFinal(body, offset + 8, length - 8)
        } catch (e: GeneralSecurityException) {
            throw UvProtocolException("message authentication failed")
        }
        counter++
        return Pair(plain[0].toInt() and 0xFF, plain.copyOfRange(1, plain.size))
    }

    private fun nonce(value: Long): ByteArray = LeWriter(12).bytes(label).u64(value).toByteArray()

    companion object {
        const val PHONE_TO_HOST = "P2H_"
        const val HOST_TO_PHONE = "H2P_"
    }
}

/** Ephemeral NIST P-256 keys for pairing; public keys travel as uncompressed points (`04 || X || Y`). */
object P256 {
    private const val POINT_SIZE = 65
    private const val COORDINATE_SIZE = 32

    fun generate(): KeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        return generator.generateKeyPair()
    }

    /** The curve's parameters, taken from a generated key (JCA has no other portable way). */
    val params: ECParameterSpec by lazy { (generate().public as ECPublicKey).params }

    fun publicBytes(keyPair: KeyPair): ByteArray = publicBytes(keyPair.public as ECPublicKey)

    fun publicBytes(key: ECPublicKey): ByteArray {
        val out = ByteArray(POINT_SIZE)
        out[0] = 4
        unsigned(key.w.affineX).copyInto(out, 1)
        unsigned(key.w.affineY).copyInto(out, 1 + COORDINATE_SIZE)
        return out
    }

    /** Parses an uncompressed point and checks that it lies on the curve. */
    fun decodePublic(bytes: ByteArray): ECPublicKey {
        if (bytes.size != POINT_SIZE || bytes[0].toInt() != 4) throw UvProtocolException("bad public key")
        val x = BigInteger(1, bytes.copyOfRange(1, 1 + COORDINATE_SIZE))
        val y = BigInteger(1, bytes.copyOfRange(1 + COORDINATE_SIZE, POINT_SIZE))
        val curve = params.curve
        val p = (curve.field as ECFieldFp).p
        if (x >= p || y >= p) throw UvProtocolException("bad public key")
        val left = y.multiply(y).mod(p)
        val right = x.multiply(x).multiply(x).add(curve.a.multiply(x)).add(curve.b).mod(p)
        if (left != right) throw UvProtocolException("public key is not on the curve")
        return try {
            KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), params)) as ECPublicKey
        } catch (e: GeneralSecurityException) {
            throw UvProtocolException("bad public key")
        }
    }

    /** ECDH: the X coordinate of the shared point, 32 bytes, big-endian. */
    fun ecdh(privateKey: PrivateKey, peerPublic: ByteArray): ByteArray {
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(privateKey)
        agreement.doPhase(decodePublic(peerPublic), true)
        val secret = agreement.generateSecret()
        return if (secret.size == COORDINATE_SIZE) secret else unsigned(BigInteger(1, secret))
    }

    /** [value] as exactly 32 big-endian bytes. */
    private fun unsigned(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        return when {
            raw.size == COORDINATE_SIZE -> raw
            raw.size > COORDINATE_SIZE -> raw.copyOfRange(raw.size - COORDINATE_SIZE, raw.size)
            else -> ByteArray(COORDINATE_SIZE - raw.size) + raw
        }
    }
}
