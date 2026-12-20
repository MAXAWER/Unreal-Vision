package com.unrealvision.stream

import java.util.TreeMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** One audio datagram: [frames] samples per channel of signed 16-bit PCM, interleaved, 48 kHz. */
class AudioPacket(val channels: Int, val frames: Int, val sequence: Int, val timeUs: Int, val pcm: ByteArray) {
    companion object {
        /** Parses an audio datagram of [session]; anything else yields null. */
        fun parse(buffer: ByteArray, length: Int, session: Int): AudioPacket? {
            if (length < UvProtocol.AUDIO_HEADER_SIZE || (buffer[0].toInt() and 0xFF) != UvProtocol.AUDIO_MAGIC) return null
            val channels = buffer[1].toInt() and 0xFF
            val frames = LeReader.getU16(buffer, 2)
            val sequence = LeReader.getU32(buffer, 4)
            if (LeReader.getU32(buffer, 8) != session) return null
            val timeUs = LeReader.getU32(buffer, 12)
            if (channels !in 1..2 || frames == 0) return null
            val pcmSize = frames * channels * 2
            if (length - UvProtocol.AUDIO_HEADER_SIZE < pcmSize) return null
            val pcm = buffer.copyOfRange(UvProtocol.AUDIO_HEADER_SIZE, UvProtocol.AUDIO_HEADER_SIZE + pcmSize)
            return AudioPacket(channels, frames, sequence, timeUs, pcm)
        }
    }
}

/**
 * A short jitter buffer between the network and the speaker.
 *
 * Playback starts (and restarts after running dry) once [targetPackets] are queued. Packets come
 * out in sequence order; a missing one is skipped as soon as a later one is due, and one that
 * arrives after its turn is dropped. A burst that piles up beyond [maxPackets] is cut back to the
 * target, so delay cannot grow. Thread-safe: the network thread pushes, the playback thread takes.
 */
class AudioJitter(private val targetPackets: Int = 6, private val maxPackets: Int = 4 * targetPackets) {

    class Stats {
        @Volatile var late = 0; internal set
        @Volatile var duplicates = 0; internal set
        @Volatile var lost = 0; internal set
        @Volatile var overflow = 0; internal set
        @Volatile var underruns = 0; internal set

        override fun toString() = "late=$late dup=$duplicates lost=$lost overflow=$overflow underruns=$underruns"
    }

    val stats = Stats()

    private val lock = ReentrantLock()
    private val ready = lock.newCondition()

    // Sequence numbers are 32 bits and wrap; they are kept as unwrapped 64-bit keys.
    private val queue = TreeMap<Long, AudioPacket>()
    private var newestKey = 0L
    private var seenAny = false
    private var nextKey = 0L
    private var playing = false
    private var buffering = true

    init {
        require(targetPackets >= 1 && maxPackets >= targetPackets)
    }

    val buffered: Int get() = lock.withLock { queue.size }

    /** Queues a packet; false when it came too late or twice. */
    fun push(packet: AudioPacket): Boolean = lock.withLock {
        val key = unwrap(packet.sequence)
        if (playing && key < nextKey) {
            stats.late++
            return false
        }
        if (queue.containsKey(key)) {
            stats.duplicates++
            return false
        }
        queue[key] = packet
        if (queue.size > maxPackets) {
            while (queue.size > targetPackets) {
                queue.pollFirstEntry()
                stats.overflow++
            }
            if (playing) nextKey = queue.firstKey()
        }
        if (!buffering || queue.size >= targetPackets) ready.signalAll()
        true
    }

    /** The next packet to play, or null while buffering or when the queue ran dry. */
    fun pop(): AudioPacket? = lock.withLock { popLocked() }

    /** Like [pop], but waits up to [timeoutMillis] for a packet. */
    fun take(timeoutMillis: Long): AudioPacket? = lock.withLock {
        var remaining = TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        var packet = popLocked()
        while (packet == null && remaining > 0) {
            remaining = ready.awaitNanos(remaining)
            packet = popLocked()
        }
        packet
    }

    fun clear() = lock.withLock {
        queue.clear()
        seenAny = false
        playing = false
        buffering = true
    }

    private fun popLocked(): AudioPacket? {
        if (buffering) {
            if (queue.size < targetPackets) return null
            buffering = false
        }
        val first = queue.pollFirstEntry()
        if (first == null) {
            buffering = true
            stats.underruns++
            return null
        }
        if (playing && first.key > nextKey) stats.lost += (first.key - nextKey).toInt()
        nextKey = first.key + 1
        playing = true
        return first.value
    }

    private fun unwrap(sequence: Int): Long {
        if (!seenAny) {
            seenAny = true
            // Start away from zero so that keys of slightly older packets stay comparable.
            newestKey = (sequence.toLong() and 0xFFFFFFFFL) + (1L shl 32)
            return newestKey
        }
        val key = newestKey + (sequence - newestKey.toInt())
        if (key > newestKey) newestKey = key
        return key
    }

    companion object {
        /** How many packets of [framesPerPacket] make up [targetMillis] of sound, at least one. */
        fun packetsFor(targetMillis: Int, framesPerPacket: Int, sampleRate: Int = UvProtocol.AUDIO_SAMPLE_RATE): Int {
            val frames = targetMillis.toLong() * sampleRate / 1000
            return maxOf(1, ((frames + framesPerPacket - 1) / framesPerPacket).toInt())
        }
    }
}
