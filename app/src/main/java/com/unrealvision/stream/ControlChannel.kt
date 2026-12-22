package com.unrealvision.stream

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

/**
 * The UVLink control connection: `u32 length` + body messages, plain until [startSecure] and
 * sealed after it.
 *
 * [read] is meant for one thread. A read timeout of the socket ([java.net.SocketTimeoutException])
 * may interrupt it in the middle of a message; the next [read] carries on where it stopped, so a
 * short socket timeout can be used as a clock tick. [write] is thread-safe and sends each message
 * with one write, which with TCP_NODELAY means one segment for small input messages.
 */
class ControlChannel(private val input: InputStream, private val output: OutputStream) {

    class Message(val type: Int, val payload: ByteArray)

    @Volatile private var sender: SecureChannel? = null
    @Volatile private var receiver: SecureChannel? = null
    private val writeLock = Any()

    // Progress of the message being read, kept across timeouts.
    private val lengthBytes = ByteArray(4)
    private var lengthRead = 0
    private var body: ByteArray? = null
    private var bodyRead = 0

    val isSecure: Boolean get() = sender != null

    /** Switches both directions to the secure phase; call before anyone reads or writes again. */
    fun startSecure(sendKey: ByteArray, sendDirection: String, receiveKey: ByteArray, receiveDirection: String) {
        synchronized(writeLock) { sender = SecureChannel(sendKey, sendDirection) }
        receiver = SecureChannel(receiveKey, receiveDirection)
    }

    fun write(type: Int, payload: ByteArray = EMPTY) {
        synchronized(writeLock) {
            val bytes = sender?.seal(type, payload) ?: UvProtocol.frame(type, payload)
            output.write(bytes)
            output.flush()
        }
    }

    /** Blocks for the next message. End of stream inside or before a message is an [EOFException]. */
    fun read(): Message {
        while (lengthRead < 4) {
            val n = input.read(lengthBytes, lengthRead, 4 - lengthRead)
            if (n < 0) throw EOFException("connection closed")
            lengthRead += n
        }
        var data = body
        if (data == null) {
            val length = LeReader.getU32(lengthBytes, 0)
            if (length < 1 || length > UvProtocol.MAX_BODY) throw UvProtocolException("bad message length $length")
            data = ByteArray(length)
            body = data
            bodyRead = 0
        }
        while (bodyRead < data.size) {
            val n = input.read(data, bodyRead, data.size - bodyRead)
            if (n < 0) throw EOFException("connection closed")
            bodyRead += n
        }
        lengthRead = 0
        body = null
        val secure = receiver
        if (secure != null) {
            val (type, payload) = secure.open(data)
            return Message(type, payload)
        }
        return Message(data[0].toInt() and 0xFF, data.copyOfRange(1, data.size))
    }

    private companion object {
        val EMPTY = ByteArray(0)
    }
}
