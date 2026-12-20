package com.unrealvision.stream

/**
 * The key schedule of UVLink pairing (pure functions). The PC shows a 6 digit PIN, the user types
 * it on the phone, and both prove they used the same PIN over an ephemeral ECDH secret `Z`; the
 * host then hands over the long-term secret `S`, sealed with the pairing key.
 */
object UvPairing {
    const val PIN_LENGTH = 6

    /** Six ASCII digits; other Unicode digits do not count. */
    fun isValidPin(pin: String): Boolean = pin.length == PIN_LENGTH && pin.all { it in '0'..'9' }

    /** `K_pair = HKDF(Z, nonceP || nonceH, "UVLink v1 pair " || PIN)`. */
    fun kPair(z: ByteArray, nonceP: ByteArray, nonceH: ByteArray, pin: String): ByteArray {
        require(isValidPin(pin)) { "PIN must be $PIN_LENGTH digits" }
        return UvCrypto.hkdf(z, nonceP + nonceH, UvCrypto.ascii("UVLink v1 pair $pin"))
    }

    fun proofPhone(kPair: ByteArray, pubP: ByteArray, pubH: ByteArray): ByteArray =
        UvCrypto.hmac(kPair, UvCrypto.ascii("UVLink pair phone"), pubP, pubH)

    fun proofHost(kPair: ByteArray, pubH: ByteArray, pubP: ByteArray): ByteArray =
        UvCrypto.hmac(kPair, UvCrypto.ascii("UVLink pair host"), pubH, pubP)

    /** Opens `sealedS` (AES-256-GCM, zero nonce); a wrong key is a [UvProtocolException]. */
    fun openSealedSecret(kPair: ByteArray, sealed: ByteArray): ByteArray {
        val secret = UvCrypto.open(kPair, ByteArray(12), sealed)
        if (secret.size != SECRET_SIZE) throw UvProtocolException("secret has the wrong size")
        return secret
    }

    /** The host's side of [openSealedSecret]. */
    fun sealSecret(kPair: ByteArray, secret: ByteArray): ByteArray = UvCrypto.seal(kPair, ByteArray(12), secret)

    const val SECRET_SIZE = 32
}
