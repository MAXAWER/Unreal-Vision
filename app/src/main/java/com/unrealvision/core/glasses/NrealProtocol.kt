package com.unrealvision.core.glasses

import java.util.zip.CRC32

/**
 * Wire protocol of the Nreal / XREAL Air family, as spoken over its two vendor HID interfaces.
 *
 * The glasses expose an "MCU" interface (display mode, brightness, buttons, firmware info) and an
 * "IMU" interface (gyroscope + accelerometer stream). Both use fixed 64 byte reports that carry a
 * CRC-32 (the zlib polynomial) computed from the length field to the end of the payload.
 *
 * This file is pure Kotlin on purpose: packets are built and parsed here and covered by unit tests,
 * the Android USB plumbing lives in [com.unrealvision.glasses.NrealAirUsb].
 */
object NrealProtocol {
    const val VENDOR_ID = 0x3318
    const val PID_AIR = 0x0424
    const val PID_AIR_2 = 0x0428
    const val PID_AIR_2_PRO = 0x0432
    const val PID_AIR_2_ULTRA = 0x0426

    const val PACKET_SIZE = 64

    private const val MCU_HEAD = 0xFD
    private const val IMU_HEAD = 0xAA
    private const val MCU_HEADER_SIZE = 22
    private const val MCU_MAX_DATA = PACKET_SIZE - MCU_HEADER_SIZE
    private const val IMU_HEADER_SIZE = 8

    // MCU requests (host -> glasses). The response repeats the id and starts with a status byte.
    const val MCU_R_BRIGHTNESS = 0x03
    const val MCU_W_BRIGHTNESS = 0x04
    const val MCU_R_DISP_MODE = 0x07
    const val MCU_W_DISP_MODE = 0x08
    const val MCU_R_GLASS_ID = 0x15
    const val MCU_R_DP_FW_VERSION = 0x16
    const val MCU_R_DSP_FW_VERSION = 0x21
    const val MCU_R_MCU_FW_VERSION = 0x26
    const val MCU_R_ACTIVATION_TIME = 0x29

    // MCU pushes (glasses -> host), not tied to a request.
    const val MCU_P_HEARTBEAT = 0x1A
    const val MCU_P_START_HEARTBEAT = 0x6C02
    const val MCU_P_DISPLAY_TOGGLED = 0x6C04
    const val MCU_P_BUTTON_PRESSED = 0x6C05
    const val MCU_P_ASYNC_TEXT_LOG = 0x6C09
    const val MCU_P_END_HEARTBEAT = 0x6C12

    // "Virtual" buttons reported by MCU_P_BUTTON_PRESSED.
    const val BUTTON_DISPLAY_TOGGLE = 0x1
    const val BUTTON_BRIGHTNESS_UP = 0x6
    const val BUTTON_BRIGHTNESS_DOWN = 0x7
    const val BUTTON_MODE_2D = 0xA
    const val BUTTON_MODE_3D = 0xB

    // IMU requests.
    const val IMU_GET_CAL_DATA_LENGTH = 0x14
    const val IMU_CAL_DATA_GET_NEXT_SEGMENT = 0x15
    const val IMU_START_IMU_DATA = 0x19
    const val IMU_GET_STATIC_ID = 0x1A

    fun isSupportedProduct(productId: Int): Boolean =
        productId == PID_AIR || productId == PID_AIR_2 || productId == PID_AIR_2_PRO || productId == PID_AIR_2_ULTRA

    fun productName(productId: Int): String = when (productId) {
        PID_AIR -> "Nreal Air"
        PID_AIR_2 -> "XREAL Air 2"
        PID_AIR_2_PRO -> "XREAL Air 2 Pro"
        PID_AIR_2_ULTRA -> "XREAL Air 2 Ultra"
        else -> "XREAL"
    }

    fun mcuInterfaceId(productId: Int): Int = if (productId == PID_AIR_2_ULTRA) 0 else 4

    fun imuInterfaceId(productId: Int): Int = if (productId == PID_AIR_2_ULTRA) 2 else 3

    fun crc32(data: ByteArray, offset: Int, length: Int): Int {
        val crc = CRC32()
        crc.update(data, offset, length)
        return crc.value.toInt()
    }

    /**
     * Builds a 64 byte MCU report:
     * `FD | crc32 | length | request id | timestamp | msg id | 5 reserved | data`.
     * `length` counts everything after itself plus itself (17 + data), and the CRC covers exactly
     * those `length` bytes.
     */
    fun buildMcuPacket(msgId: Int, data: ByteArray = EMPTY, requestId: Int = DEFAULT_REQUEST_ID): ByteArray {
        require(data.size <= MCU_MAX_DATA) { "MCU payload too long: ${data.size}" }
        val packet = ByteArray(PACKET_SIZE)
        val length = 17 + data.size
        packet[0] = MCU_HEAD.toByte()
        putU16(packet, 5, length)
        putU32(packet, 7, requestId)
        putU32(packet, 11, 0)
        putU16(packet, 15, msgId)
        data.copyInto(packet, MCU_HEADER_SIZE)
        putU32(packet, 1, crc32(packet, 5, length))
        return packet
    }

    /** Parses an MCU report. Returns null when the buffer is not an MCU packet. */
    fun parseMcuPacket(raw: ByteArray, received: Int = raw.size): McuPacket? {
        if (received < MCU_HEADER_SIZE || (raw[0].toInt() and 0xFF) != MCU_HEAD) return null
        val length = getU16(raw, 5)
        val msgId = getU16(raw, 15)
        var dataLength = length - 17
        if (dataLength < 0) return null
        dataLength = minOf(dataLength, received - MCU_HEADER_SIZE, MCU_MAX_DATA)
        return McuPacket(msgId, raw.copyOfRange(MCU_HEADER_SIZE, MCU_HEADER_SIZE + dataLength))
    }

    /** Builds a 64 byte IMU report: `AA | crc32 | length | msg id | data`, length = 3 + data. */
    fun buildImuPacket(msgId: Int, data: ByteArray = EMPTY): ByteArray {
        require(data.size <= PACKET_SIZE - IMU_HEADER_SIZE) { "IMU payload too long: ${data.size}" }
        val packet = ByteArray(PACKET_SIZE)
        val length = 3 + data.size
        packet[0] = IMU_HEAD.toByte()
        putU16(packet, 5, length)
        packet[7] = msgId.toByte()
        data.copyInto(packet, IMU_HEADER_SIZE)
        putU32(packet, 1, crc32(packet, 5, length))
        return packet
    }

    fun imuStreamCommand(enable: Boolean): ByteArray =
        buildImuPacket(IMU_START_IMU_DATA, byteArrayOf(if (enable) 1 else 0))

    /**
     * Parses one IMU data report (signature `01 02`). Other reports on the IMU interface (command
     * responses start with `AA`) yield null.
     */
    fun parseImuSample(raw: ByteArray, received: Int = raw.size): ImuSample? {
        if (received < 42 || raw[0].toInt() != 0x01 || raw[1].toInt() != 0x02) return null
        val timestampNs = getU64(raw, 4)
        val gyroMul = getS16(raw, 12).toFloat()
        val gyroDiv = getS32(raw, 14).toFloat()
        val accelMul = getS16(raw, 27).toFloat()
        val accelDiv = getS32(raw, 29).toFloat()
        if (gyroDiv == 0f || accelDiv == 0f) return null
        val gyroScale = gyroMul / gyroDiv
        val accelScale = accelMul / accelDiv
        return ImuSample(
            timestampNs = timestampNs,
            gyroX = getS24(raw, 18) * gyroScale,
            gyroY = getS24(raw, 21) * gyroScale,
            gyroZ = getS24(raw, 24) * gyroScale,
            accelX = getS24(raw, 33) * accelScale,
            accelY = getS24(raw, 36) * accelScale,
            accelZ = getS24(raw, 39) * accelScale,
        )
    }

    private const val DEFAULT_REQUEST_ID = 0x1337
    private val EMPTY = ByteArray(0)

    private fun putU16(buffer: ByteArray, offset: Int, value: Int) {
        buffer[offset] = value.toByte()
        buffer[offset + 1] = (value ushr 8).toByte()
    }

    private fun putU32(buffer: ByteArray, offset: Int, value: Int) {
        buffer[offset] = value.toByte()
        buffer[offset + 1] = (value ushr 8).toByte()
        buffer[offset + 2] = (value ushr 16).toByte()
        buffer[offset + 3] = (value ushr 24).toByte()
    }

    private fun getU16(buffer: ByteArray, offset: Int): Int =
        (buffer[offset].toInt() and 0xFF) or ((buffer[offset + 1].toInt() and 0xFF) shl 8)

    private fun getS16(buffer: ByteArray, offset: Int): Int = getU16(buffer, offset).toShort().toInt()

    private fun getS24(buffer: ByteArray, offset: Int): Int {
        val value = (buffer[offset].toInt() and 0xFF) or
            ((buffer[offset + 1].toInt() and 0xFF) shl 8) or
            ((buffer[offset + 2].toInt() and 0xFF) shl 16)
        return (value shl 8) shr 8
    }

    private fun getS32(buffer: ByteArray, offset: Int): Int =
        (buffer[offset].toInt() and 0xFF) or
            ((buffer[offset + 1].toInt() and 0xFF) shl 8) or
            ((buffer[offset + 2].toInt() and 0xFF) shl 16) or
            ((buffer[offset + 3].toInt() and 0xFF) shl 24)

    private fun getU64(buffer: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 7 downTo 0) {
            value = (value shl 8) or (buffer[offset + i].toLong() and 0xFF)
        }
        return value
    }
}

/** A decoded MCU report. For responses `data[0]` is a status byte (0 = ok) followed by the payload. */
class McuPacket(val msgId: Int, val data: ByteArray) {
    val status: Int get() = if (data.isEmpty()) -1 else data[0].toInt() and 0xFF
    val isOk: Boolean get() = status == 0
    val payload: ByteArray get() = if (data.size <= 1) ByteArray(0) else data.copyOfRange(1, data.size)

    /** Payload interpreted as a zero terminated ASCII string (firmware versions, serial number). */
    fun payloadText(): String {
        val bytes = payload
        var end = bytes.indexOf(0)
        if (end < 0) end = bytes.size
        return String(bytes, 0, end, Charsets.US_ASCII).trim()
    }

    /** Decodes a [NrealProtocol.MCU_P_BUTTON_PRESSED] push. */
    fun asButtonEvent(): ButtonEvent? {
        if (msgId != NrealProtocol.MCU_P_BUTTON_PRESSED || data.size < 9) return null
        return ButtonEvent(
            physical = data[0].toInt() and 0xFF,
            virtual = data[4].toInt() and 0xFF,
            value = data[8].toInt() and 0xFF,
        )
    }
}

data class ButtonEvent(val physical: Int, val virtual: Int, val value: Int)

/**
 * One IMU reading in the sensor's own axes. Gyroscope values are degrees per second, accelerometer
 * values are in g. [timestampNs] is the glasses' own monotonic clock.
 */
data class ImuSample(
    val timestampNs: Long,
    val gyroX: Float,
    val gyroY: Float,
    val gyroZ: Float,
    val accelX: Float,
    val accelY: Float,
    val accelZ: Float,
) {
    /** Head yaw rate in rad/s, positive when turning the head to the left. */
    val yawRate: Float get() = Math.toRadians(gyroZ.toDouble()).toFloat()

    /** Head pitch rate in rad/s, positive when looking up. */
    val pitchRate: Float get() = -Math.toRadians(gyroX.toDouble()).toFloat()

    /** Head roll rate in rad/s. */
    val rollRate: Float get() = Math.toRadians(gyroY.toDouble()).toFloat()
}

/** Display timings the glasses can be switched to with [NrealProtocol.MCU_W_DISP_MODE]. */
enum class GlassesDisplayMode(
    val code: Int,
    val width: Int,
    val height: Int,
    val refreshRate: Int,
    /** True when the left and right halves of the frame go to different eyes. */
    val sideBySide: Boolean,
) {
    MIRROR_60(0x01, 1920, 1080, 60, false),
    SBS_60(0x03, 3840, 1080, 60, true),
    SBS_72(0x04, 3840, 1080, 72, true),
    MIRROR_72(0x05, 1920, 1080, 72, false),
    HALF_SBS_60(0x08, 1920, 1080, 60, true),
    SBS_90(0x09, 3840, 1080, 90, true),
    MIRROR_90(0x0A, 1920, 1080, 90, false),
    MIRROR_120(0x0B, 1920, 1080, 120, false);

    companion object {
        fun fromCode(code: Int): GlassesDisplayMode? = entries.firstOrNull { it.code == code }

        /** Refresh rates selectable for a 2D (mirror) or full side-by-side picture. */
        fun refreshRates(sideBySide: Boolean): List<Int> =
            candidates(sideBySide).map { it.refreshRate }.sorted()

        /**
         * The mode for the requested layout whose refresh rate is the highest one not above
         * [refreshRate]; falls back to the slowest mode when the request is below all of them.
         */
        fun pick(sideBySide: Boolean, refreshRate: Int): GlassesDisplayMode {
            val modes = candidates(sideBySide).sortedBy { it.refreshRate }
            return modes.lastOrNull { it.refreshRate <= refreshRate } ?: modes.first()
        }

        /**
         * The mode to ask the glasses for while they are in [now], or null to leave them alone.
         * [refreshRate] 0 means that the user wants no particular one: then only the layout counts.
         */
        fun wanted(now: GlassesDisplayMode?, sideBySide: Boolean, refreshRate: Int): GlassesDisplayMode? {
            if (refreshRate == 0 && (now?.sideBySide ?: false) == sideBySide) return null
            return pick(sideBySide, refreshRate).takeIf { it != now }
        }

        private fun candidates(sideBySide: Boolean): List<GlassesDisplayMode> =
            entries.filter { it.sideBySide == sideBySide && it != HALF_SBS_60 }
    }
}
