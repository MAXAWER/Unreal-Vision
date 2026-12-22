package com.unrealvision.stream

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoAssemblerTest {

    private val session = 0xC0FFEE01.toInt()
    private val vectorPackets = Vectors.hexList("video.packets")

    private fun sha256(data: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(data).hex()

    private fun frameBytes(size: Int, seed: Int = 0): ByteArray = ByteArray(size) { ((it * 7 + 3 + seed) and 0xFF).toByte() }

    /** Feeds packets and returns every frame that came out. */
    private fun VideoAssembler.feed(packets: List<ByteArray>): List<Frame> =
        packets.mapNotNull { onPacket(it, it.size) }

    @Test
    fun testPacketizerReproducesTheVectorPackets() {
        val packets = packetize(frameBytes(10000), number = 5, session = session, timeUs = 123456, keyframe = true, hevc = true)
        assertEquals(vectorPackets.size, packets.size)
        for (i in packets.indices) assertArrayEquals("packet $i", vectorPackets[i], packets[i])
    }

    @Test
    fun vectorPacketsInOrderGiveTheFrame() {
        val assembler = VideoAssembler(session)
        val frames = assembler.feed(vectorPackets)

        assertEquals(1, frames.size)
        val frame = frames[0]
        assertEquals(Vectors.string("video.frame_sha256"), sha256(frame.data))
        assertEquals(5, frame.number)
        assertTrue(frame.keyframe)
        assertTrue(frame.hevc)
        assertEquals(123456, frame.timeUs)
        assertFalse(assembler.needsKeyframe)
        assertEquals(0, assembler.stats.packetsRecovered)
    }

    @Test
    fun oneLossPerGroupIsRepaired() {
        // Sending order: data 0-7, parity 0, data 8, parity 1. Drop data 3 and data 8.
        val packets = vectorPackets.filterIndexed { i, _ -> i != 3 && i != 9 }
        val assembler = VideoAssembler(session)
        val frames = assembler.feed(packets)

        assertEquals(1, frames.size)
        assertEquals(Vectors.string("video.frame_sha256"), sha256(frames[0].data))
        assertEquals(2, assembler.stats.packetsRecovered)
    }

    @Test
    fun theLastShortPacketIsRepairedToItsRealSize() {
        // Frame of 2 data packets: 1176 + 5 bytes; lose the short one.
        val data = frameBytes(1181)
        val packets = packetize(data, number = 1, session = session, timeUs = 0, keyframe = true, hevc = false)
        val assembler = VideoAssembler(session)
        val frames = assembler.feed(listOf(packets[0], packets[2]))

        assertEquals(1, frames.size)
        assertArrayEquals(data, frames[0].data)
        assertFalse(frames[0].hevc)
    }

    @Test
    fun twoLossesInOneGroupDropTheFrameUntilTheNextKeyframe() {
        val assembler = VideoAssembler(session)
        assertEquals(1, assembler.feed(vectorPackets).size)

        val broken = packetize(frameBytes(10000, 1), number = 6, session = session, timeUs = 1, keyframe = false, hevc = true)
        assertTrue(assembler.feed(broken.filterIndexed { i, _ -> i != 2 && i != 3 }).isEmpty())

        // The next frame completes: frame 6 is given up, frame 7 cannot be decoded without it.
        val next = packetize(frameBytes(3000, 2), number = 7, session = session, timeUs = 2, keyframe = false, hevc = true)
        assertTrue(assembler.feed(next).isEmpty())
        assertTrue(assembler.needsKeyframe)
        assertEquals(1, assembler.stats.framesLost)

        val stillBroken = packetize(frameBytes(3000, 3), number = 8, session = session, timeUs = 3, keyframe = false, hevc = true)
        assertTrue(assembler.feed(stillBroken).isEmpty())
        assertTrue(assembler.needsKeyframe)

        val key = packetize(frameBytes(5000, 4), number = 9, session = session, timeUs = 4, keyframe = true, hevc = true)
        val frames = assembler.feed(key)
        assertEquals(listOf(9), frames.map { it.number })
        assertFalse(assembler.needsKeyframe)
        assertEquals(2, assembler.stats.framesSkipped)
    }

    @Test
    fun theFirstFramesWaitForAKeyframe() {
        val assembler = VideoAssembler(session)
        assertTrue(assembler.needsKeyframe)
        val delta = packetize(frameBytes(500), number = 1, session = session, timeUs = 0, keyframe = false, hevc = true)
        assertTrue(assembler.feed(delta).isEmpty())
        val key = packetize(frameBytes(500), number = 2, session = session, timeUs = 0, keyframe = true, hevc = true)
        assertEquals(1, assembler.feed(key).size)
    }

    @Test
    fun packetsOfTwoFramesArrivingMixedUpGiveBothFramesInOrder() {
        val a = packetize(frameBytes(6000, 1), number = 10, session = session, timeUs = 10, keyframe = true, hevc = true)
        val b = packetize(frameBytes(4000, 2), number = 11, session = session, timeUs = 11, keyframe = false, hevc = true)
        // Each frame's own packets shuffled, and b starts before a has finished.
        val order = listOf(a[3], a[0], b[1], a[1], a[5], b[0], a[2], a[4], a[6], b[3], b[2], b[4])
        val assembler = VideoAssembler(session)
        val frames = assembler.feed(order)

        assertEquals(listOf(10, 11), frames.map { it.number })
        assertArrayEquals(frameBytes(6000, 1), frames[0].data)
        assertArrayEquals(frameBytes(4000, 2), frames[1].data)
    }

    @Test
    fun aNewerFrameCompletingFirstMakesTheOlderOneLost() {
        val a = packetize(frameBytes(6000, 1), number = 10, session = session, timeUs = 10, keyframe = true, hevc = true)
        val b = packetize(frameBytes(1000, 2), number = 11, session = session, timeUs = 11, keyframe = true, hevc = true)
        val assembler = VideoAssembler(session)
        val frames = assembler.feed(a.take(3) + b + a.drop(3))

        // b is a keyframe, so it can be shown; a's late packets are ignored.
        assertEquals(listOf(11), frames.map { it.number })
        assertEquals(1, assembler.stats.framesLost)
    }

    @Test
    fun packetsOfAnotherSessionAreIgnored() {
        val assembler = VideoAssembler(0x12345678)
        assertTrue(assembler.feed(vectorPackets).isEmpty())
        assertEquals(vectorPackets.size, assembler.stats.packetsIgnored)
        assertTrue(assembler.needsKeyframe)
    }

    @Test
    fun malformedPacketsAreIgnored() {
        val assembler = VideoAssembler(session)
        val good = vectorPackets[0]
        val bad = listOf(
            good.copyOf(10),
            good.copyOf().also { it[0] = 0x41 },
            // size field larger than the datagram
            good.copyOf(good.size - 1),
            // index 9 >= count 9
            good.copyOf().also { it[2] = 9 },
            // frameSize too big for count
            good.copyOf().also { it[12] = 0xFF.toByte(); it[13] = 0xFF.toByte() },
            // a data packet whose size does not match its position
            packetize(frameBytes(1176 * 2), number = 5, session = session, timeUs = 0, keyframe = true, hevc = true)[0]
                .let { p -> p.copyOf().also { ByteBuffer.wrap(it, 6, 2).order(ByteOrder.LITTLE_ENDIAN).putShort(1000) } },
        )
        for (p in bad) assertNull(assembler.onPacket(p, p.size))
        assertEquals(bad.size, assembler.stats.packetsIgnored)
        // A good stream still comes through afterwards.
        assertEquals(1, assembler.feed(vectorPackets).size)
    }

    @Test
    fun duplicatesAndLatePacketsDoNotProduceASecondFrame() {
        val assembler = VideoAssembler(session)
        val frames = assembler.feed(vectorPackets + vectorPackets)
        assertEquals(1, frames.size)
    }

    @Test
    fun aDecoderRequestForAKeyframeHoldsBackDeltaFrames() {
        val assembler = VideoAssembler(session)
        assertEquals(1, assembler.feed(vectorPackets).size)
        assembler.requireKeyframe()
        assertTrue(assembler.needsKeyframe)

        val delta = packetize(frameBytes(800), number = 6, session = session, timeUs = 0, keyframe = false, hevc = true)
        assertTrue(assembler.feed(delta).isEmpty())
        val key = packetize(frameBytes(800), number = 7, session = session, timeUs = 0, keyframe = true, hevc = true)
        assertEquals(1, assembler.feed(key).size)
        assertFalse(assembler.needsKeyframe)
    }

    @Test
    fun atMostThreeFramesAreKeptInFlight() {
        val assembler = VideoAssembler(session)
        assertEquals(1, assembler.feed(vectorPackets).size)
        // Frames 6, 7, 8 each lose their last packet; frame 9 starts and pushes frame 6 out.
        for (n in 6..8) {
            val p = packetize(frameBytes(3000, n), number = n, session = session, timeUs = 0, keyframe = false, hevc = true)
            assertTrue(assembler.feed(p.dropLast(2)).isEmpty())
        }
        assertFalse(assembler.needsKeyframe)
        val nine = packetize(frameBytes(3000, 9), number = 9, session = session, timeUs = 0, keyframe = false, hevc = true)
        assembler.onPacket(nine[0], nine[0].size)
        assertTrue(assembler.needsKeyframe)
        assertEquals(1, assembler.stats.framesLost)
    }

    @Test
    fun frameNumbersWrapAround() {
        val assembler = VideoAssembler(session)
        val last = packetize(frameBytes(100), number = -1, session = session, timeUs = 0, keyframe = true, hevc = true)
        val first = packetize(frameBytes(100), number = 0, session = session, timeUs = 0, keyframe = false, hevc = true)
        val frames = assembler.feed(last + first)
        assertEquals(listOf(-1, 0), frames.map { it.number })
    }

    @Test
    fun statsCountReceivedPacketsAndBytes() {
        val assembler = VideoAssembler(session)
        assembler.feed(vectorPackets)
        assertEquals(vectorPackets.size, assembler.stats.packetsReceived)
        assertEquals(vectorPackets.sumOf { it.size }.toLong(), assembler.stats.bytesReceived)
        assertEquals(1, assembler.stats.framesDelivered)
        assertNotNull(assembler.stats.toString())
    }
}

/** The host's packetizer (a port of `tools/uvlink_vectors.py`), for building test streams. */
fun packetize(frame: ByteArray, number: Int, session: Int, timeUs: Int, keyframe: Boolean, hevc: Boolean): List<ByteArray> {
    val payload = UvProtocol.VIDEO_PAYLOAD_SIZE
    val group = UvProtocol.VIDEO_GROUP
    val count = maxOf(1, (frame.size + payload - 1) / payload)
    val flags = (if (keyframe) 1 else 0) or (if (hevc) 4 else 0)
    val chunks = (0 until count).map { frame.copyOfRange(it * payload, minOf((it + 1) * payload, frame.size)) }
    val out = ArrayList<ByteArray>()
    fun header(f: Int, index: Int, size: Int): ByteBuffer =
        ByteBuffer.allocate(UvProtocol.VIDEO_HEADER_SIZE + size).order(ByteOrder.LITTLE_ENDIAN)
            .put(0x56).put(f.toByte()).putShort(index.toShort()).putShort(count.toShort()).putShort(size.toShort())
            .putInt(number).putInt(frame.size).putInt(session).putInt(timeUs)
    for (g in 0 until (count + group - 1) / group) {
        val members = chunks.subList(g * group, minOf((g + 1) * group, count))
        members.forEachIndexed { k, chunk -> out.add(header(flags, g * group + k, chunk.size).put(chunk).array()) }
        val parity = ByteArray(members.maxOf { it.size })
        for (chunk in members) for (j in chunk.indices) parity[j] = (parity[j].toInt() xor chunk[j].toInt()).toByte()
        out.add(header(flags or 2, g, parity.size).put(parity).array())
    }
    return out
}

/** A long stream over a link that loses 2 % of its datagrams at random. */
class VideoLossSimulationTest {
    @Test
    fun aLossyLinkNeverHandsOutABrokenReferenceChain() {
        val session = 0x0BADF00D
        val random = java.util.Random(20261220)
        val assembler = VideoAssembler(session)
        val sent = HashMap<Int, ByteArray>()
        val keyframes = HashSet<Int>()
        var delivered = 0
        var lastDelivered = -1
        var expectKeyframe = true
        val ms = 1_000_000L
        var now = 0L
        val requester = KeyframeRequester(startNanos = 0)
        var requests = 0
        var requestedSince = -1L

        for (number in 0 until 3000) {
            // The host answers a keyframe request with the next frame.
            val keyframe = number % 300 == 0 || (requestedSince >= 0 && now - requestedSince >= 10 * ms)
            if (keyframe) requestedSince = -1
            val data = ByteArray(if (keyframe) 30_000 + random.nextInt(30_000) else 500 + random.nextInt(12_000)) { random.nextInt().toByte() }
            sent[number] = data
            if (keyframe) keyframes.add(number)
            for (packet in packetize(data, number, session, timeUs = number, keyframe = keyframe, hevc = true)) {
                if (random.nextDouble() < 0.02) continue
                val frame = assembler.onPacket(packet, packet.size)
                if (frame != null) {
                    assertArrayEquals(sent[frame.number], frame.data)
                    assertTrue(frame.number > lastDelivered)
                    if (frame.number != lastDelivered + 1) expectKeyframe = true
                    if (expectKeyframe) assertTrue("frame ${frame.number} after a loss must be a keyframe", frame.keyframe)
                    expectKeyframe = false
                    lastDelivered = frame.number
                    delivered++
                }
                if (requester.shouldRequest(assembler.needsKeyframe, now)) {
                    requests++
                    if (requestedSince < 0) requestedSince = now
                }
            }
            now += 8 * ms // 120 fps
        }
        val stats = assembler.stats
        assertTrue("recovered ${stats.packetsRecovered}", stats.packetsRecovered > 100)
        assertTrue("lost ${stats.framesLost}", stats.framesLost > 0)
        assertTrue("delivered $delivered", delivered > 2000)
        // At most one request per 250 ms over the 24 s stream.
        assertTrue("requests $requests", requests in 1..(3000 * 8 / 250 + 1))
    }
}
