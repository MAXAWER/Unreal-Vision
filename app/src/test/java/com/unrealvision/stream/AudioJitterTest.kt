package com.unrealvision.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioJitterTest {

    private val session = 0xC0FFEE01.toInt()

    private fun packet(sequence: Int) = AudioPacket(channels = 2, frames = 240, sequence = sequence, timeUs = 0, pcm = ByteArray(960))

    private fun AudioJitter.drain(): List<Int> {
        val out = ArrayList<Int>()
        while (true) out.add(pop()?.sequence ?: return out)
    }

    @Test
    fun theVectorPacketParses() {
        val raw = Vectors.hex("audio_packet")
        val packet = AudioPacket.parse(raw, raw.size, session)!!

        assertEquals(2, packet.channels)
        assertEquals(240, packet.frames)
        assertEquals(7, packet.sequence)
        assertEquals(654321, packet.timeUs)
        assertEquals(240 * 2 * 2, packet.pcm.size)
        // Second stereo frame of the ramp: (10, -10).
        assertEquals(10, (packet.pcm[4].toInt() and 0xFF) or (packet.pcm[5].toInt() shl 8))
        assertEquals(-10, (packet.pcm[6].toInt() and 0xFF) or (packet.pcm[7].toInt() shl 8))
    }

    @Test
    fun foreignTruncatedAndOddPacketsAreRejected() {
        val raw = Vectors.hex("audio_packet")
        assertNull(AudioPacket.parse(raw, raw.size, 1))
        assertNull(AudioPacket.parse(raw, raw.size - 1, session))
        assertNull(AudioPacket.parse(raw.copyOf().also { it[0] = 0x56 }, raw.size, session))
        assertNull(AudioPacket.parse(raw.copyOf().also { it[1] = 0 }, raw.size, session))
        assertNull(AudioPacket.parse(raw, 10, session))
    }

    @Test
    fun nothingPlaysUntilTheTargetIsBuffered() {
        val jitter = AudioJitter(targetPackets = 3)
        jitter.push(packet(0))
        jitter.push(packet(1))
        assertNull(jitter.pop())
        jitter.push(packet(2))
        assertEquals(listOf(0, 1, 2), jitter.drain())
    }

    @Test
    fun packetsAreSortedBySequence() {
        val jitter = AudioJitter(targetPackets = 3)
        jitter.push(packet(12))
        jitter.push(packet(10))
        jitter.push(packet(11))
        assertEquals(listOf(10, 11, 12), jitter.drain())
    }

    @Test
    fun latePacketsAndDuplicatesAreDropped() {
        val jitter = AudioJitter(targetPackets = 2)
        assertTrue(jitter.push(packet(5)))
        assertFalse(jitter.push(packet(5)))
        jitter.push(packet(6))
        assertEquals(5, jitter.pop()!!.sequence)
        assertFalse(jitter.push(packet(4)))
        assertFalse(jitter.push(packet(5)))
        // A packet that was already played counts as late, not as a duplicate.
        assertEquals(2, jitter.stats.late)
        assertEquals(1, jitter.stats.duplicates)
    }

    @Test
    fun aMissingPacketIsSkippedWhenLaterOnesAreThere() {
        val jitter = AudioJitter(targetPackets = 2)
        jitter.push(packet(0))
        jitter.push(packet(2))
        jitter.push(packet(3))
        assertEquals(listOf(0, 2, 3), jitter.drain())
        assertEquals(1, jitter.stats.lost)
        // The skipped packet arriving now is late.
        assertFalse(jitter.push(packet(1)))
    }

    @Test
    fun anUnderrunBuffersAgainBeforePlaying() {
        val jitter = AudioJitter(targetPackets = 2)
        jitter.push(packet(0))
        jitter.push(packet(1))
        assertEquals(listOf(0, 1), jitter.drain())
        assertEquals(1, jitter.stats.underruns)
        jitter.push(packet(2))
        assertNull(jitter.pop())
        jitter.push(packet(3))
        assertEquals(listOf(2, 3), jitter.drain())
    }

    @Test
    fun aBurstBeyondTheLimitIsTrimmedBackToTheTarget() {
        val jitter = AudioJitter(targetPackets = 2, maxPackets = 4)
        for (s in 0..4) jitter.push(packet(s))
        assertEquals(3, jitter.stats.overflow)
        assertEquals(2, jitter.buffered)
        jitter.push(packet(5))
        assertEquals(listOf(3, 4, 5), jitter.drain())
        assertFalse(jitter.push(packet(2)))
    }

    @Test
    fun sequenceNumbersWrapAround() {
        val jitter = AudioJitter(targetPackets = 3)
        jitter.push(packet(0))
        jitter.push(packet(-1))
        jitter.push(packet(-2))
        assertEquals(listOf(-2, -1, 0), jitter.drain())
    }

    @Test
    fun takeReturnsNullAfterItsTimeoutAndDataAsSoonAsItIsReady() {
        val jitter = AudioJitter(targetPackets = 1)
        assertNull(jitter.take(5))
        val pusher = Thread {
            Thread.sleep(20)
            jitter.push(packet(1))
        }
        pusher.start()
        assertEquals(1, jitter.take(2000)!!.sequence)
        pusher.join()
    }

    @Test
    fun theTargetCoversThirtyMillisecondsOfFiveMillisecondPackets() {
        assertEquals(6, AudioJitter.packetsFor(targetMillis = 30, framesPerPacket = 240, sampleRate = 48000))
        assertEquals(3, AudioJitter.packetsFor(targetMillis = 30, framesPerPacket = 480, sampleRate = 48000))
        assertEquals(1, AudioJitter.packetsFor(targetMillis = 1, framesPerPacket = 480, sampleRate = 48000))
    }
}
