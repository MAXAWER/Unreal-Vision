package com.unrealvision.stream

/**
 * Little-endian byte writing and reading for UVLink messages. Every integer on the wire is
 * little-endian; strings are UTF-8 with a `u8` length in front.
 */
internal class LeWriter(capacity: Int = 32) {
    private var buffer = ByteArray(capacity)
    private var size = 0

    fun u8(value: Int): LeWriter = apply {
        ensure(1)
        buffer[size++] = value.toByte()
    }

    fun u16(value: Int): LeWriter = apply {
        ensure(2)
        buffer[size++] = value.toByte()
        buffer[size++] = (value ushr 8).toByte()
    }

    fun u32(value: Int): LeWriter = apply {
        ensure(4)
        for (shift in 0 until 32 step 8) buffer[size++] = (value ushr shift).toByte()
    }

    fun u64(value: Long): LeWriter = apply {
        ensure(8)
        for (shift in 0 until 64 step 8) buffer[size++] = (value ushr shift).toByte()
    }

    fun f32(value: Float): LeWriter = u32(java.lang.Float.floatToIntBits(value))

    fun bytes(value: ByteArray): LeWriter = apply {
        ensure(value.size)
        value.copyInto(buffer, size)
        size += value.size
    }

    /** A UTF-8 string with a `u8` length, cut at a character boundary to fit 255 bytes. */
    fun string8(value: String): LeWriter {
        var utf8 = value.toByteArray(Charsets.UTF_8)
        if (utf8.size > 255) {
            var end = 255
            // Do not split a multi-byte character: continuation bytes look like 10xxxxxx.
            while (end > 0 && (utf8[end].toInt() and 0xC0) == 0x80) end--
            utf8 = utf8.copyOf(end)
        }
        return u8(utf8.size).bytes(utf8)
    }

    fun toByteArray(): ByteArray = buffer.copyOf(size)

    private fun ensure(extra: Int) {
        if (size + extra > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, size + extra))
    }
}

/** Reads a message payload; running past its end is a [UvProtocolException]. */
internal class LeReader(private val buffer: ByteArray, private var position: Int = 0, private val end: Int = buffer.size) {
    val remaining: Int get() = end - position

    fun u8(): Int {
        need(1)
        return buffer[position++].toInt() and 0xFF
    }

    fun u16(): Int {
        need(2)
        val value = getU16(buffer, position)
        position += 2
        return value
    }

    fun s16(): Int = u16().toShort().toInt()

    /** A `u32` as its raw 32 bits; use `toLong() and 0xFFFFFFFF` where the full range matters. */
    fun u32(): Int {
        need(4)
        val value = getU32(buffer, position)
        position += 4
        return value
    }

    fun u64(): Long {
        need(8)
        val value = getU64(buffer, position)
        position += 8
        return value
    }

    fun bytes(count: Int): ByteArray {
        need(count)
        val value = buffer.copyOfRange(position, position + count)
        position += count
        return value
    }

    fun rest(): ByteArray = bytes(remaining)

    fun string8(): String {
        val length = u8()
        return String(bytes(length), Charsets.UTF_8)
    }

    private fun need(count: Int) {
        if (count < 0 || position + count > end) throw UvProtocolException("message too short")
    }

    companion object {
        fun getU16(buffer: ByteArray, offset: Int): Int =
            (buffer[offset].toInt() and 0xFF) or ((buffer[offset + 1].toInt() and 0xFF) shl 8)

        fun getU32(buffer: ByteArray, offset: Int): Int =
            (buffer[offset].toInt() and 0xFF) or
                ((buffer[offset + 1].toInt() and 0xFF) shl 8) or
                ((buffer[offset + 2].toInt() and 0xFF) shl 16) or
                ((buffer[offset + 3].toInt() and 0xFF) shl 24)

        fun getU64(buffer: ByteArray, offset: Int): Long =
            (getU32(buffer, offset).toLong() and 0xFFFFFFFFL) or (getU32(buffer, offset + 4).toLong() shl 32)
    }
}
