package com.unrealvision.stream

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference

/**
 * A connected pair of loopback sockets: the phone's end and a fake host's end, each wrapped in a
 * [ControlChannel]. [host] runs a script on its own thread and then closes the host's end;
 * [join] rethrows what the script threw.
 */
class Loopback(phoneTimeoutMillis: Int = 100) : Closeable {
    private val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
    val phoneSocket = Socket(InetAddress.getLoopbackAddress(), server.localPort)
    val hostSocket: Socket = server.accept()
    val phone: ControlChannel
    val hostChannel: ControlChannel
    private var hostThread: Thread? = null
    private val hostFailure = AtomicReference<Throwable?>()

    init {
        phoneSocket.soTimeout = phoneTimeoutMillis
        hostSocket.soTimeout = 5000
        phone = ControlChannel(phoneSocket.getInputStream(), phoneSocket.getOutputStream())
        hostChannel = ControlChannel(hostSocket.getInputStream(), hostSocket.getOutputStream())
    }

    fun host(script: (ControlChannel) -> Unit) {
        hostThread = Thread {
            try {
                script(hostChannel)
            } catch (t: Throwable) {
                hostFailure.set(t)
            } finally {
                // Like the real host, close the connection once the script is done.
                hostSocket.close()
            }
        }.also { it.start() }
    }

    fun join() {
        hostThread?.join(5000)
        hostFailure.get()?.let { throw AssertionError("fake host failed", it) }
    }

    override fun close() {
        phoneSocket.close()
        hostSocket.close()
        server.close()
    }
}

/** The host's half of pairing, for tests. */
class FakePairingHost(
    private val channel: ControlChannel,
    private val pin: String = "123456",
    val secret: ByteArray = ByteArray(32) { 0x5A },
    val hostId: ByteArray = ByteArray(16) { (0x10 + it).toByte() },
) {
    private val keyPair = P256.generate()
    private val pubH = P256.publicBytes(keyPair)
    private val nonceH = UvCrypto.randomBytes(16)
    private lateinit var request: UvProtocol.PairRequest
    private lateinit var kPair: ByteArray

    fun readRequest(): UvProtocol.PairRequest {
        val message = channel.read()
        check(message.type == UvProtocol.PAIR_REQUEST) { "expected PAIR_REQUEST, got ${message.type}" }
        request = UvProtocol.PairRequest.decode(message.payload)
        return request
    }

    fun sendChallenge() {
        val z = P256.ecdh(keyPair.private, request.publicKey)
        kPair = UvPairing.kPair(z, request.nonce, nonceH, pin)
        channel.write(UvProtocol.PAIR_CHALLENGE, UvProtocol.PairChallenge(pubH, nonceH).encode())
    }

    /** Reads one PAIR_PROOF; true when the phone used the right PIN. */
    fun readProof(): Boolean {
        val message = channel.read()
        check(message.type == UvProtocol.PAIR_PROOF) { "expected PAIR_PROOF, got ${message.type}" }
        return UvCrypto.sameBytes(message.payload, UvPairing.proofPhone(kPair, request.publicKey, pubH))
    }

    fun accept(proof: ByteArray = UvPairing.proofHost(kPair, pubH, request.publicKey)) {
        channel.write(UvProtocol.PAIR_ACCEPT, UvProtocol.PairAccept(proof, hostId, UvPairing.sealSecret(kPair, secret)).encode())
    }

    fun reject(reason: Int) = channel.write(UvProtocol.REJECT, UvProtocol.reject(reason))
}
