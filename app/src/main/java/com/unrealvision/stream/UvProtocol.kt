package com.unrealvision.stream

import java.io.IOException

/** A peer sent something UVLink does not allow: the connection must be dropped. */
open class UvProtocolException(message: String) : IOException(message)

/**
 * Byte layouts of UVLink v1, the link between this app and the Unreal Vision program on a PC.
 * The authority is `docs/uvlink/PROTOCOL.md`; the unit tests check every layout against
 * `docs/uvlink/vectors.json`, which the PC program is tested against too.
 *
 * Pure Kotlin: sockets, decoding and playback live in the other classes of this package.
 * Payload encoders return the bytes after the type byte; [frame] adds the plain-phase framing and
 * [SecureChannel.seal] the secure one. Decoders throw [UvProtocolException] on short payloads and
 * ignore trailing bytes, so that a later protocol revision can append fields.
 */
object UvProtocol {
    const val VERSION = 1

    const val DISCOVERY_PORT = 49500
    const val CONTROL_PORT = 49501
    const val POSE_PORT = 49502

    /** Largest TCP message body. */
    const val MAX_BODY = 1 shl 20

    // Discovery flags (UVLA).
    const val HOST_STEAMVR = 1
    const val HOST_VIRTUAL_DISPLAY = 2
    const val HOST_SERVICE = 4

    // Plain phase: pairing.
    const val PAIR_REQUEST = 0x01
    const val PAIR_CHALLENGE = 0x02
    const val PAIR_PROOF = 0x03
    const val PAIR_ACCEPT = 0x04
    const val REJECT = 0x05

    // Plain phase: session start.
    const val HELLO = 0x10
    const val CHALLENGE = 0x11
    const val PROOF = 0x12
    const val WELCOME = 0x13

    // Secure phase: control.
    const val START = 0x20
    const val STARTED = 0x21
    const val STOP = 0x22
    const val ERROR = 0x23

    // Secure phase: input, phone -> host.
    const val MOUSE_ABS = 0x30
    const val MOUSE_REL = 0x31
    const val MOUSE_BUTTON = 0x32
    const val WHEEL = 0x33
    const val KEY = 0x34
    const val TEXT = 0x35
    const val KEYFRAME_REQUEST = 0x36
    const val PING = 0x37
    const val STATS = 0x38
    const val BITRATE = 0x39

    // Secure phase: host -> phone.
    const val CURSOR_SHAPE = 0x40
    const val CURSOR_POS = 0x41
    const val DISPLAY_CHANGED = 0x42
    const val PONG = 0x47
    const val HOST_STATS = 0x48

    // REJECT reasons.
    const val REJECT_WRONG_PIN = 1
    const val REJECT_CANCELLED = 2
    const val REJECT_TIMED_OUT = 3
    const val REJECT_BUSY = 4
    const val REJECT_UNKNOWN_DEVICE = 5
    const val REJECT_BAD_PROOF = 6
    const val REJECT_PAIRING_OFF = 7

    // STOP reasons.
    const val STOP_USER = 0
    const val STOP_ERROR = 1
    const val STOP_REPLACED = 2

    // START fields.
    const val KIND_DESKTOP = 0
    const val KIND_STEAMVR = 1
    const val CODECS_H264 = 1
    const val CODECS_HEVC = 2
    const val START_AUDIO = 1
    const val START_MAKE_PRIMARY = 2
    const val START_SOFTWARE_ENCODER = 4
    const val DISPLAY_VIRTUAL = 0
    const val DISPLAY_DUPLICATE = 1
    const val DISPLAY_VIRTUAL_PRIMARY = 2

    // STARTED / DISPLAY_CHANGED codec.
    const val CODEC_H264 = 1
    const val CODEC_HEVC = 2
    const val STARTED_AUDIO = 1

    // MOUSE_BUTTON buttons.
    const val BUTTON_LEFT = 1
    const val BUTTON_RIGHT = 2
    const val BUTTON_MIDDLE = 3
    const val BUTTON_BACK = 4
    const val BUTTON_FORWARD = 5

    // KEY flags.
    const val KEY_DOWN = 1
    const val KEY_EXTENDED = 2

    /** One wheel notch. */
    const val WHEEL_NOTCH = 120

    // Video datagrams (host -> phone).
    const val VIDEO_MAGIC = 0x56
    const val VIDEO_HEADER_SIZE = 24
    const val VIDEO_PAYLOAD_SIZE = 1176
    const val VIDEO_GROUP = 8
    const val VIDEO_KEYFRAME = 1
    const val VIDEO_PARITY = 2
    const val VIDEO_HEVC = 4

    // Audio datagrams (host -> phone): PCM s16le, interleaved.
    const val AUDIO_MAGIC = 0x41
    const val AUDIO_HEADER_SIZE = 16
    const val AUDIO_SAMPLE_RATE = 48000

    // Head pose datagrams (phone -> host).
    const val POSE_MAGIC = 0x50

    private val DISCOVERY_REQUEST_MAGIC = "UVLD".toByteArray(Charsets.US_ASCII)
    private val DISCOVERY_REPLY_MAGIC = "UVLA".toByteArray(Charsets.US_ASCII)
    const val HOST_ID_SIZE = 16
    const val DEVICE_ID_SIZE = 16
    const val NONCE_SIZE = 16
    const val PUBLIC_KEY_SIZE = 65
    const val PROOF_SIZE = 32
    const val SEALED_SECRET_SIZE = 48

    /** Plain-phase framing: `u32 length, u8 type, payload`. */
    fun frame(type: Int, payload: ByteArray): ByteArray =
        LeWriter(5 + payload.size).u32(1 + payload.size).u8(type).bytes(payload).toByteArray()

    /** The first [count] bytes of a payload that must be at least that long. */
    fun bytes(payload: ByteArray, count: Int): ByteArray = LeReader(payload).bytes(count)

    // Discovery

    /** `"UVLD" u8 version u16 replyPort`; port 0 asks the host to answer the request's source port. */
    fun discoveryRequest(replyPort: Int = 0): ByteArray =
        LeWriter(7).bytes(DISCOVERY_REQUEST_MAGIC).u8(VERSION).u16(replyPort).toByteArray()

    /** The host's answer and announcement; used by tests standing in for a host. */
    fun discoveryReply(flags: Int, controlPort: Int, hostId: ByteArray, name: String): ByteArray {
        require(hostId.size == HOST_ID_SIZE)
        return LeWriter().bytes(DISCOVERY_REPLY_MAGIC).u8(VERSION).u8(flags).u16(controlPort)
            .bytes(hostId).string8(name).toByteArray()
    }

    /** Parses a UVLA datagram that came from [address]; anything else yields null. */
    fun parseDiscoveryReply(packet: ByteArray, length: Int, address: String): HostInfo? {
        if (length < 4 + 1 + 1 + 2 + HOST_ID_SIZE + 1) return null
        for (i in DISCOVERY_REPLY_MAGIC.indices) if (packet[i] != DISCOVERY_REPLY_MAGIC[i]) return null
        return try {
            val reader = LeReader(packet, 4, length)
            if (reader.u8() != VERSION) return null
            val flags = reader.u8()
            val port = reader.u16()
            val id = reader.bytes(HOST_ID_SIZE)
            val name = reader.string8()
            if (port == 0) return null
            HostInfo(hexId(id), name, address, port, flags)
        } catch (e: UvProtocolException) {
            null
        }
    }

    /** Lowercase hex of a host or device id. */
    fun hexId(id: ByteArray): String {
        val digits = "0123456789abcdef"
        val out = StringBuilder(id.size * 2)
        for (b in id) out.append(digits[(b.toInt() ushr 4) and 0xF]).append(digits[b.toInt() and 0xF])
        return out.toString()
    }

    /** The bytes of a [hexId]; null when [hex] is not an even-length hex string. */
    fun idBytes(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(hex[2 * i], 16)
            val lo = Character.digit(hex[2 * i + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    // Pairing

    class PairRequest(val deviceId: ByteArray, val publicKey: ByteArray, val nonce: ByteArray, val deviceName: String) {
        fun encode(): ByteArray = LeWriter(128).bytes(deviceId).bytes(publicKey).bytes(nonce).string8(deviceName).toByteArray()

        companion object {
            fun decode(payload: ByteArray): PairRequest {
                val r = LeReader(payload)
                return PairRequest(r.bytes(DEVICE_ID_SIZE), r.bytes(PUBLIC_KEY_SIZE), r.bytes(NONCE_SIZE), r.string8())
            }
        }
    }

    class PairChallenge(val publicKey: ByteArray, val nonce: ByteArray) {
        fun encode(): ByteArray = LeWriter(81).bytes(publicKey).bytes(nonce).toByteArray()

        companion object {
            fun decode(payload: ByteArray): PairChallenge {
                val r = LeReader(payload)
                return PairChallenge(r.bytes(PUBLIC_KEY_SIZE), r.bytes(NONCE_SIZE))
            }
        }
    }

    class PairAccept(val proof: ByteArray, val hostId: ByteArray, val sealedSecret: ByteArray) {
        fun encode(): ByteArray = LeWriter(96).bytes(proof).bytes(hostId).bytes(sealedSecret).toByteArray()

        companion object {
            fun decode(payload: ByteArray): PairAccept {
                val r = LeReader(payload)
                return PairAccept(r.bytes(PROOF_SIZE), r.bytes(HOST_ID_SIZE), r.bytes(SEALED_SECRET_SIZE))
            }
        }
    }

    fun reject(reason: Int): ByteArray = byteArrayOf(reason.toByte())

    fun rejectReason(payload: ByteArray): Int = LeReader(payload).u8()

    // Session

    class Hello(val deviceId: ByteArray, val nonce: ByteArray, val version: Int = VERSION) {
        fun encode(): ByteArray = LeWriter(33).bytes(deviceId).bytes(nonce).u8(version).toByteArray()

        companion object {
            fun decode(payload: ByteArray): Hello {
                val r = LeReader(payload)
                return Hello(r.bytes(DEVICE_ID_SIZE), r.bytes(NONCE_SIZE), r.u8())
            }
        }
    }

    data class Start(
        val kind: Int,
        val udpPort: Int,
        val width: Int,
        val height: Int,
        val fps: Int,
        val bitrateKbps: Int,
        val codecs: Int,
        val flags: Int,
        val display: Int,
        val monitor: Int,
    ) {
        fun encode(): ByteArray = LeWriter(17).u8(kind).u16(udpPort).u16(width).u16(height).u16(fps)
            .u32(bitrateKbps).u8(codecs).u8(flags).u8(display).u8(monitor).toByteArray()

        companion object {
            fun decode(payload: ByteArray): Start {
                val r = LeReader(payload)
                return Start(r.u8(), r.u16(), r.u16(), r.u16(), r.u16(), r.u32(), r.u8(), r.u8(), r.u8(), r.u8())
            }
        }
    }

    data class Started(
        val sessionId: Int,
        val width: Int,
        val height: Int,
        val fps: Int,
        val codec: Int,
        val poseUdpPort: Int,
        val flags: Int,
    ) {
        val audio: Boolean get() = flags and STARTED_AUDIO != 0

        fun encode(): ByteArray = LeWriter(14).u32(sessionId).u16(width).u16(height).u16(fps).u8(codec)
            .u16(poseUdpPort).u8(flags).toByteArray()

        companion object {
            fun decode(payload: ByteArray): Started {
                val r = LeReader(payload)
                return Started(r.u32(), r.u16(), r.u16(), r.u16(), r.u8(), r.u16(), r.u8())
            }
        }
    }

    fun stop(reason: Int): ByteArray = byteArrayOf(reason.toByte())

    fun stopReason(payload: ByteArray): Int = LeReader(payload).u8()

    /** ERROR: a code and a message meant for the user, in Russian. */
    data class HostError(val code: Int, val message: String) {
        fun encode(): ByteArray = LeWriter().u8(code).string8(message).toByteArray()

        companion object {
            fun decode(payload: ByteArray): HostError {
                val r = LeReader(payload)
                return HostError(r.u8(), r.string8())
            }
        }
    }

    // Input, phone -> host

    fun mouseAbs(x: Int, y: Int): ByteArray = LeWriter(4).u16(x.coerceIn(0, 0xFFFF)).u16(y.coerceIn(0, 0xFFFF)).toByteArray()

    fun mouseRel(dx: Int, dy: Int): ByteArray = LeWriter(4).u16(clampS16(dx)).u16(clampS16(dy)).toByteArray()

    fun mouseButton(button: Int, down: Boolean): ByteArray = byteArrayOf(button.toByte(), if (down) 1 else 0)

    /** Wheel motion, [WHEEL_NOTCH] per notch; positive is up and right. */
    fun wheel(vertical: Int, horizontal: Int): ByteArray =
        LeWriter(4).u16(clampS16(vertical)).u16(clampS16(horizontal)).toByteArray()

    /** A Windows virtual key; [scanCode] 0 lets the host derive it. [flags]: [KEY_DOWN], [KEY_EXTENDED]. */
    fun key(virtualKey: Int, scanCode: Int, flags: Int): ByteArray =
        LeWriter(5).u16(virtualKey).u16(scanCode).u8(flags).toByteArray()

    fun text(value: String): ByteArray = value.toByteArray(Charsets.UTF_8)

    fun ping(phoneNanos: Long): ByteArray = LeWriter(8).u64(phoneNanos).toByteArray()

    fun pingNanos(payload: ByteArray): Long = LeReader(payload).u64()

    fun stats(framesShown: Int, framesLost: Int, packetsRecovered: Int, decodeMicros: Int, latencyMicros: Int): ByteArray =
        LeWriter(20).u32(framesShown).u32(framesLost).u32(packetsRecovered).u32(decodeMicros).u32(latencyMicros)
            .toByteArray()

    fun bitrate(kbps: Int): ByteArray = LeWriter(4).u32(kbps).toByteArray()

    // Host -> phone

    /** The PC's pointer image: BGRA, straight alpha, at most 256×256. */
    class CursorShape(val width: Int, val height: Int, val hotX: Int, val hotY: Int, val pixels: ByteArray) {
        fun encode(): ByteArray = LeWriter(8 + pixels.size).u16(width).u16(height).u16(hotX).u16(hotY).bytes(pixels)
            .toByteArray()

        /** The pixels as Android colour ints (`0xAARRGGBB`, not premultiplied), row by row. */
        fun argb(): IntArray = IntArray(width * height) { i ->
            val o = i * 4
            (pixels[o].toInt() and 0xFF) or
                ((pixels[o + 1].toInt() and 0xFF) shl 8) or
                ((pixels[o + 2].toInt() and 0xFF) shl 16) or
                ((pixels[o + 3].toInt() and 0xFF) shl 24)
        }

        companion object {
            const val MAX_SIZE = 256

            fun decode(payload: ByteArray): CursorShape {
                val r = LeReader(payload)
                val width = r.u16()
                val height = r.u16()
                val hotX = r.u16()
                val hotY = r.u16()
                if (width !in 1..MAX_SIZE || height !in 1..MAX_SIZE) throw UvProtocolException("cursor size")
                return CursorShape(width, height, hotX, hotY, r.bytes(width * height * 4))
            }
        }
    }

    /** Position of the pointer's hot spot in stream pixels. */
    data class CursorPos(val x: Int, val y: Int, val visible: Boolean) {
        fun encode(): ByteArray = LeWriter(5).u16(x).u16(y).u8(if (visible) 1 else 0).toByteArray()

        companion object {
            fun decode(payload: ByteArray): CursorPos {
                val r = LeReader(payload)
                return CursorPos(r.s16(), r.s16(), r.u8() != 0)
            }
        }
    }

    data class DisplayChanged(val width: Int, val height: Int, val fps: Int, val codec: Int) {
        fun encode(): ByteArray = LeWriter(7).u16(width).u16(height).u16(fps).u8(codec).toByteArray()

        companion object {
            fun decode(payload: ByteArray): DisplayChanged {
                val r = LeReader(payload)
                return DisplayChanged(r.u16(), r.u16(), r.u16(), r.u8())
            }
        }
    }

    data class Pong(val phoneNanos: Long, val hostMicros: Long) {
        fun encode(): ByteArray = LeWriter(16).u64(phoneNanos).u64(hostMicros).toByteArray()

        companion object {
            fun decode(payload: ByteArray): Pong {
                val r = LeReader(payload)
                return Pong(r.u64(), r.u64())
            }
        }
    }

    data class HostStats(val encodeMicros: Int, val captureFps: Int, val bitrateKbps: Int) {
        fun encode(): ByteArray = LeWriter(12).u32(encodeMicros).u32(captureFps).u32(bitrateKbps).toByteArray()

        companion object {
            fun decode(payload: ByteArray): HostStats {
                val r = LeReader(payload)
                return HostStats(r.u32(), r.u32(), r.u32())
            }
        }
    }

    private fun clampS16(value: Int): Int = value.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
}
