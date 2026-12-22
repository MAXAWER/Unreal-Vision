package com.unrealvision.stream

/**
 * Opens a session on a fresh control connection (no Android code): HELLO / CHALLENGE / PROOF /
 * WELCOME with the paired secret, the switch to the secure phase, then START and the host's
 * STARTED. Failures the user should know about are [UvLinkException]s with a Russian message;
 * socket errors and timeouts pass through.
 */
object SessionHandshake {

    /** The stream the host started, and messages it sent before STARTED (to be handled next). */
    class Result(val started: UvProtocol.Started, val pending: List<ControlChannel.Message>)

    fun run(
        channel: ControlChannel,
        deviceId: ByteArray,
        secret: ByteArray,
        start: UvProtocol.Start,
        nonceP: ByteArray = UvCrypto.randomBytes(UvProtocol.NONCE_SIZE),
    ): Result {
        channel.write(UvProtocol.HELLO, UvProtocol.Hello(deviceId, nonceP).encode())
        val challenge = channel.read()
        val nonceH = when (challenge.type) {
            UvProtocol.CHALLENGE -> UvProtocol.bytes(challenge.payload, UvProtocol.NONCE_SIZE)
            UvProtocol.REJECT -> throw rejected(challenge)
            else -> throw UvLinkException(UvMessages.INCOMPATIBLE)
        }
        channel.write(UvProtocol.PROOF, UvSession.proofPhone(secret, deviceId, nonceP, nonceH))
        val welcome = channel.read()
        when (welcome.type) {
            UvProtocol.WELCOME -> {
                val proof = UvProtocol.bytes(welcome.payload, UvProtocol.PROOF_SIZE)
                if (!UvCrypto.sameBytes(proof, UvSession.proofHost(secret, nonceH, nonceP))) {
                    throw UvLinkException(UvMessages.HOST_NOT_AUTHENTIC)
                }
            }
            UvProtocol.REJECT -> throw rejected(welcome)
            else -> throw UvLinkException(UvMessages.INCOMPATIBLE)
        }
        channel.startSecure(
            UvSession.keyP2h(secret, nonceP, nonceH), SecureChannel.PHONE_TO_HOST,
            UvSession.keyH2p(secret, nonceP, nonceH), SecureChannel.HOST_TO_PHONE,
        )
        channel.write(UvProtocol.START, start.encode())
        val pending = ArrayList<ControlChannel.Message>()
        while (true) {
            val message = channel.read()
            when (message.type) {
                UvProtocol.STARTED -> return Result(UvProtocol.Started.decode(message.payload), pending)
                UvProtocol.ERROR -> throw UvLinkException(UvProtocol.HostError.decode(message.payload).message)
                UvProtocol.STOP -> throw UvLinkException(UvMessages.stop(UvProtocol.stopReason(message.payload)))
                else -> if (pending.size < MAX_PENDING) pending.add(message)
            }
        }
    }

    private fun rejected(message: ControlChannel.Message): UvLinkException {
        val reason = UvProtocol.rejectReason(message.payload)
        return UvLinkException(UvMessages.reject(reason), reason)
    }

    private const val MAX_PENDING = 64
}
