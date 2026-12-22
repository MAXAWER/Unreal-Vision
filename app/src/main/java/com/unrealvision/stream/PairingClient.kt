package com.unrealvision.stream

import java.io.IOException
import java.net.SocketTimeoutException
import java.security.KeyPair

/**
 * The phone's side of pairing on an open control connection (no Android code).
 *
 * [run] sends PAIR_REQUEST, waits for the challenge and then for the host's answer to each PIN the
 * user types ([submitPin], from another thread). The host either answers a wrong PIN with
 * REJECT(1) and waits for another try, or waits silently; a PIN that gets no answer within
 * [answerTimeoutMillis] is therefore taken as wrong too. [run] needs the socket's read timeout set
 * to a short tick (a few hundred ms) and returns after exactly one of [Listener.onPaired] or
 * [Listener.onFailed], or after [cancel] with neither.
 */
class PairingClient(
    private val channel: ControlChannel,
    private val deviceId: ByteArray,
    private val deviceName: String,
    private val listener: Listener,
    private val answerTimeoutMillis: Long = 3000,
    private val totalTimeoutMillis: Long = 130_000,
) {
    /** Called on the thread that runs [run]. */
    interface Listener {
        /** A PIN is wanted; [message] says why the previous one did not work, or is null. */
        fun onPinNeeded(message: String?)

        fun onPaired(hostId: String, secret: ByteArray)

        fun onFailed(message: String)
    }

    private class Challenge(val pubP: ByteArray, val nonceP: ByteArray, val pubH: ByteArray, val nonceH: ByteArray, val z: ByteArray)

    private val lock = Any()
    private var challenge: Challenge? = null
    private val tried = ArrayList<ByteArray>() // K_pair of every PIN sent
    private var proofSentAt = 0L // nanoTime of the unanswered proof, 0 if none
    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
    }

    /** Sends the proof for [pin]; false when it is not 6 digits or no PIN is wanted yet. */
    fun submitPin(pin: String): Boolean {
        if (!UvPairing.isValidPin(pin)) return false
        val c = synchronized(lock) { challenge } ?: return false
        val kPair = UvPairing.kPair(c.z, c.nonceP, c.nonceH, pin)
        synchronized(lock) {
            tried.add(kPair)
            proofSentAt = System.nanoTime()
        }
        return try {
            channel.write(UvProtocol.PAIR_PROOF, UvPairing.proofPhone(kPair, c.pubP, c.pubH))
            true
        } catch (e: IOException) {
            false // the reading side reports the closed connection
        }
    }

    fun run() {
        val keyPair: KeyPair = P256.generate()
        val pubP = P256.publicBytes(keyPair)
        val nonceP = UvCrypto.randomBytes(UvProtocol.NONCE_SIZE)
        val started = System.nanoTime()
        var rejectedPin = false
        try {
            channel.write(UvProtocol.PAIR_REQUEST, UvProtocol.PairRequest(deviceId, pubP, nonceP, deviceName).encode())
            while (!cancelled) {
                val message = try {
                    channel.read()
                } catch (e: SocketTimeoutException) {
                    val now = System.nanoTime()
                    if (now - started > totalTimeoutMillis * 1_000_000) {
                        fail(UvMessages.reject(UvProtocol.REJECT_TIMED_OUT))
                        return
                    }
                    val unanswered = synchronized(lock) {
                        val late = proofSentAt != 0L && now - proofSentAt > answerTimeoutMillis * 1_000_000
                        if (late) proofSentAt = 0L
                        late
                    }
                    if (unanswered) listener.onPinNeeded(UvMessages.WRONG_PIN)
                    continue
                }
                when (message.type) {
                    UvProtocol.PAIR_CHALLENGE -> {
                        val c = UvProtocol.PairChallenge.decode(message.payload)
                        val z = P256.ecdh(keyPair.private, c.publicKey)
                        synchronized(lock) {
                            if (challenge != null) throw UvProtocolException("second challenge")
                            challenge = Challenge(pubP, nonceP, c.publicKey, c.nonce, z)
                        }
                        if (!cancelled) listener.onPinNeeded(null)
                    }
                    UvProtocol.PAIR_ACCEPT -> {
                        accept(UvProtocol.PairAccept.decode(message.payload))
                        return
                    }
                    UvProtocol.REJECT -> {
                        val reason = UvProtocol.rejectReason(message.payload)
                        if (reason != UvProtocol.REJECT_WRONG_PIN) {
                            fail(UvMessages.reject(reason))
                            return
                        }
                        rejectedPin = true
                        synchronized(lock) { proofSentAt = 0L }
                        if (!cancelled) listener.onPinNeeded(UvMessages.WRONG_PIN)
                    }
                    else -> throw UvProtocolException("unexpected message ${message.type} while pairing")
                }
            }
        } catch (e: UvProtocolException) {
            fail(UvMessages.INCOMPATIBLE)
        } catch (e: IOException) {
            fail(if (rejectedPin) UvMessages.WRONG_PIN_FINAL else UvMessages.PAIRING_ABORTED)
        }
    }

    private fun accept(accept: UvProtocol.PairAccept) {
        val c = synchronized(lock) { challenge }
        val kPair = synchronized(lock) {
            if (c == null) null else tried.lastOrNull { UvCrypto.sameBytes(accept.proof, UvPairing.proofHost(it, c.pubH, c.pubP)) }
        }
        if (kPair == null) {
            fail(UvMessages.HOST_NOT_AUTHENTIC)
            return
        }
        val secret = try {
            UvPairing.openSealedSecret(kPair, accept.sealedSecret)
        } catch (e: UvProtocolException) {
            fail(UvMessages.HOST_NOT_AUTHENTIC)
            return
        }
        if (!cancelled) listener.onPaired(UvProtocol.hexId(accept.hostId), secret)
    }

    private fun fail(message: String) {
        if (!cancelled) listener.onFailed(message)
    }
}
