package com.unrealvision.stream

/**
 * The key schedule of a UVLink session (pure functions): both sides prove they know the paired
 * secret `S` over fresh nonces, then derive one AES key per direction.
 */
object UvSession {
    fun proofPhone(secret: ByteArray, deviceId: ByteArray, nonceP: ByteArray, nonceH: ByteArray): ByteArray =
        UvCrypto.hmac(secret, UvCrypto.ascii("UVLink hello phone"), deviceId, nonceP, nonceH)

    fun proofHost(secret: ByteArray, nonceH: ByteArray, nonceP: ByteArray): ByteArray =
        UvCrypto.hmac(secret, UvCrypto.ascii("UVLink hello host"), nonceH, nonceP)

    fun keyP2h(secret: ByteArray, nonceP: ByteArray, nonceH: ByteArray): ByteArray =
        UvCrypto.hkdf(secret, nonceP + nonceH, UvCrypto.ascii("UVLink v1 p2h"))

    fun keyH2p(secret: ByteArray, nonceP: ByteArray, nonceH: ByteArray): ByteArray =
        UvCrypto.hkdf(secret, nonceP + nonceH, UvCrypto.ascii("UVLink v1 h2p"))
}
