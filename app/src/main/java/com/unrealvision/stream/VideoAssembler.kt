package com.unrealvision.stream

/** One encoded access unit (Annex-B; parameter sets in front of every keyframe), ready to decode. */
class Frame(val number: Int, val keyframe: Boolean, val hevc: Boolean, val data: ByteArray, val timeUs: Int)

/**
 * Rebuilds encoded frames from the host's video datagrams.
 *
 * A frame is cut into data packets of 1176 bytes; after every group of 8 comes a parity packet
 * (their XOR), so one lost packet per group is rebuilt here. Frames are handed out in order, as
 * soon as they are complete: when a frame completes, every older one still being assembled is
 * given up. After any loss nothing is handed out until the next keyframe ([needsKeyframe]), so
 * the decoder never sees a broken reference chain. At most [MAX_IN_FLIGHT] frames are assembled
 * at once. Packets of another session (a restarted host) are ignored.
 *
 * Not thread-safe: one receiving thread calls [onPacket]; [requireKeyframe] may come from any
 * thread (the decoder after an error).
 */
class VideoAssembler(private val session: Int) {

    class Stats {
        @Volatile var packetsReceived = 0; internal set
        @Volatile var bytesReceived = 0L; internal set
        @Volatile var packetsIgnored = 0; internal set
        @Volatile var packetsRecovered = 0; internal set
        @Volatile var framesDelivered = 0; internal set

        /** Frames that could not be completed. */
        @Volatile var framesLost = 0; internal set

        /** Complete frames that were not handed out while waiting for a keyframe. */
        @Volatile var framesSkipped = 0; internal set

        override fun toString() =
            "packets=$packetsReceived ignored=$packetsIgnored recovered=$packetsRecovered " +
                "frames=$framesDelivered lost=$framesLost skipped=$framesSkipped"
    }

    val stats = Stats()

    private val inFlight = ArrayList<Partial>(MAX_IN_FLIGHT)
    private var lastNumber = 0
    private var hasLast = false
    private var waitingForKeyframe = true
    @Volatile private var keyframeRequested = false

    /** True until a keyframe is handed out, again after a loss or [requireKeyframe]. */
    val needsKeyframe: Boolean get() = waitingForKeyframe || keyframeRequested

    /** Holds back everything up to the next keyframe (the decoder lost its state). */
    fun requireKeyframe() {
        keyframeRequested = true
    }

    /** Takes one datagram; returns the frame it completed, if one can be decoded now. */
    fun onPacket(buffer: ByteArray, length: Int): Frame? {
        val header = parse(buffer, length)
        if (header == null) {
            stats.packetsIgnored++
            return null
        }
        stats.packetsReceived++
        stats.bytesReceived += length
        if (hasLast && header.number - lastNumber <= 0) return null // late or repeated

        var partial = inFlight.firstOrNull { it.number == header.number }
        if (partial == null) {
            if (inFlight.size >= MAX_IN_FLIGHT) evictOldest()
            partial = Partial(header)
            inFlight.add(partial)
        } else if (!partial.matches(header)) {
            stats.packetsIgnored++
            return null
        }
        stats.packetsRecovered += partial.add(header, buffer)
        return if (partial.isComplete) complete(partial) else null
    }

    private fun complete(frame: Partial): Frame? {
        inFlight.remove(frame)
        var lost = 0
        val iterator = inFlight.iterator()
        while (iterator.hasNext()) {
            val other = iterator.next()
            if (other.number - frame.number < 0) {
                iterator.remove()
                if (!hasLast) lost++
            }
        }
        if (hasLast) lost = frame.number - lastNumber - 1
        if (lost > 0) {
            stats.framesLost += lost
            waitingForKeyframe = true
        }
        lastNumber = frame.number
        hasLast = true
        if (keyframeRequested) {
            keyframeRequested = false
            waitingForKeyframe = true
        }
        if (waitingForKeyframe && !frame.keyframe) {
            stats.framesSkipped++
            return null
        }
        waitingForKeyframe = false
        stats.framesDelivered++
        return Frame(frame.number, frame.keyframe, frame.hevc, frame.data, frame.timeUs)
    }

    /** Gives up the oldest frame being assembled to make room for a new one. */
    private fun evictOldest() {
        var oldest = inFlight[0]
        for (p in inFlight) if (p.number - oldest.number < 0) oldest = p
        inFlight.remove(oldest)
        stats.framesLost += if (hasLast) oldest.number - lastNumber else 1
        lastNumber = oldest.number
        hasLast = true
        waitingForKeyframe = true
    }

    private class Header(
        val flags: Int,
        val index: Int,
        val count: Int,
        val size: Int,
        val number: Int,
        val frameSize: Int,
        val timeUs: Int,
    ) {
        val parity: Boolean get() = flags and UvProtocol.VIDEO_PARITY != 0
    }

    /** Reads and checks a datagram header; null when the packet is not a valid one of [session]. */
    private fun parse(buffer: ByteArray, length: Int): Header? {
        if (length < UvProtocol.VIDEO_HEADER_SIZE || (buffer[0].toInt() and 0xFF) != UvProtocol.VIDEO_MAGIC) return null
        if (LeReader.getU32(buffer, 16) != session) return null
        val header = Header(
            flags = buffer[1].toInt() and 0xFF,
            index = LeReader.getU16(buffer, 2),
            count = LeReader.getU16(buffer, 4),
            size = LeReader.getU16(buffer, 6),
            number = LeReader.getU32(buffer, 8),
            frameSize = LeReader.getU32(buffer, 12),
            timeUs = LeReader.getU32(buffer, 20),
        )
        val count = header.count
        val frameSize = header.frameSize
        if (count < 1 || frameSize < 1 || frameSize > MAX_FRAME_SIZE) return null
        if (frameSize > count * PAYLOAD || frameSize <= (count - 1) * PAYLOAD) return null
        if (header.size > length - UvProtocol.VIDEO_HEADER_SIZE) return null
        val lastSize = frameSize - (count - 1) * PAYLOAD
        val expected = if (header.parity) {
            val groups = (count + GROUP - 1) / GROUP
            if (header.index >= groups) return null
            if (header.index * GROUP == count - 1) lastSize else PAYLOAD
        } else {
            if (header.index >= count) return null
            if (header.index == count - 1) lastSize else PAYLOAD
        }
        return if (header.size == expected) header else null
    }

    /** A frame being put together. */
    private class Partial(first: Header) {
        val number = first.number
        val count = first.count
        val frameSize = first.frameSize
        val keyframe = first.flags and UvProtocol.VIDEO_KEYFRAME != 0
        val hevc = first.flags and UvProtocol.VIDEO_HEVC != 0
        val timeUs = first.timeUs
        val data = ByteArray(frameSize)
        private val have = BooleanArray(count)
        private var haveCount = 0
        private val parity = arrayOfNulls<ByteArray>((count + GROUP - 1) / GROUP)

        val isComplete: Boolean get() = haveCount == count

        fun matches(header: Header): Boolean = header.count == count && header.frameSize == frameSize

        /** Stores a packet; returns how many packets it let us rebuild (0 or 1). */
        fun add(header: Header, buffer: ByteArray): Int {
            val group: Int
            if (header.parity) {
                group = header.index
                if (parity[group] != null) return 0
                parity[group] = buffer.copyOfRange(UvProtocol.VIDEO_HEADER_SIZE, UvProtocol.VIDEO_HEADER_SIZE + header.size)
            } else {
                if (have[header.index]) return 0
                buffer.copyInto(data, header.index * PAYLOAD, UvProtocol.VIDEO_HEADER_SIZE, UvProtocol.VIDEO_HEADER_SIZE + header.size)
                have[header.index] = true
                haveCount++
                group = header.index / GROUP
            }
            return repair(group)
        }

        private fun sizeOf(index: Int): Int = if (index == count - 1) frameSize - (count - 1) * PAYLOAD else PAYLOAD

        /** Rebuilds the one missing data packet of [group] from its parity packet, if possible. */
        private fun repair(group: Int): Int {
            val xor = parity[group] ?: return 0
            val start = group * GROUP
            val end = minOf(start + GROUP, count)
            var missing = -1
            for (i in start until end) {
                if (!have[i]) {
                    if (missing >= 0) return 0
                    missing = i
                }
            }
            if (missing < 0) return 0
            val size = sizeOf(missing)
            val out = xor.copyOf(size)
            for (i in start until end) {
                if (i == missing) continue
                val offset = i * PAYLOAD
                val n = minOf(sizeOf(i), size)
                for (b in 0 until n) out[b] = (out[b].toInt() xor data[offset + b].toInt()).toByte()
            }
            out.copyInto(data, missing * PAYLOAD)
            have[missing] = true
            haveCount++
            parity[group] = null
            return 1
        }
    }

    companion object {
        const val MAX_IN_FLIGHT = 3
        const val MAX_FRAME_SIZE = 16 shl 20
        private const val PAYLOAD = UvProtocol.VIDEO_PAYLOAD_SIZE
        private const val GROUP = UvProtocol.VIDEO_GROUP
    }
}
