package com.unrealvision.core.glasses

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NrealProtocolTest {

    private fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun imuStartCommandMatchesTheKnownWireBytes() {
        // Captured from working drivers: the bytes that switch the IMU stream on.
        val expectedPrefix = bytes(0xAA, 0xC5, 0xD1, 0x21, 0x42, 0x04, 0x00, 0x19, 0x01)
        val packet = NrealProtocol.imuStreamCommand(true)

        assertEquals(NrealProtocol.PACKET_SIZE, packet.size)
        assertArrayEquals(expectedPrefix, packet.copyOfRange(0, expectedPrefix.size))
        assertTrue(packet.drop(expectedPrefix.size).all { it.toInt() == 0 })
    }

    @Test
    fun imuStopCommandDiffersOnlyInPayloadAndChecksum() {
        val start = NrealProtocol.imuStreamCommand(true)
        val stop = NrealProtocol.imuStreamCommand(false)

        assertEquals(0x00, stop[8].toInt())
        assertEquals(start[7], stop[7])
        assertFalse(start.copyOfRange(1, 5).contentEquals(stop.copyOfRange(1, 5)))
    }

    @Test
    fun mcuPacketHasTheDocumentedLayout() {
        val packet = NrealProtocol.buildMcuPacket(NrealProtocol.MCU_W_DISP_MODE, bytes(0x0B))

        assertEquals(64, packet.size)
        assertEquals(0xFD, packet[0].toInt() and 0xFF)
        // length = 17 header bytes after the checksum + 1 data byte, little endian
        assertEquals(18, packet[5].toInt())
        assertEquals(0, packet[6].toInt())
        // request id 0x1337, little endian
        assertArrayEquals(bytes(0x37, 0x13, 0x00, 0x00), packet.copyOfRange(7, 11))
        // message id, little endian
        assertArrayEquals(bytes(0x08, 0x00), packet.copyOfRange(15, 17))
        assertEquals(0x0B, packet[22].toInt())
    }

    @Test
    fun mcuChecksumCoversLengthThroughPayload() {
        val packet = NrealProtocol.buildMcuPacket(NrealProtocol.MCU_R_DISP_MODE)
        val stored = (packet[1].toInt() and 0xFF) or ((packet[2].toInt() and 0xFF) shl 8) or
            ((packet[3].toInt() and 0xFF) shl 16) or ((packet[4].toInt() and 0xFF) shl 24)

        assertEquals(NrealProtocol.crc32(packet, 5, 17), stored)
    }

    @Test
    fun mcuResponseRoundTripExposesStatusAndPayload() {
        // A response repeats the message id; data = status byte + value.
        val raw = NrealProtocol.buildMcuPacket(NrealProtocol.MCU_R_DISP_MODE, bytes(0x00, 0x0B))
        val packet = NrealProtocol.parseMcuPacket(raw)

        assertNotNull(packet)
        assertEquals(NrealProtocol.MCU_R_DISP_MODE, packet!!.msgId)
        assertTrue(packet.isOk)
        assertArrayEquals(bytes(0x0B), packet.payload)
    }

    @Test
    fun mcuErrorStatusIsNotOk() {
        val raw = NrealProtocol.buildMcuPacket(NrealProtocol.MCU_W_DISP_MODE, bytes(0x01))
        assertFalse(NrealProtocol.parseMcuPacket(raw)!!.isOk)
    }

    @Test
    fun sixteenBitEventIdsSurviveParsing() {
        val raw = NrealProtocol.buildMcuPacket(
            NrealProtocol.MCU_P_BUTTON_PRESSED,
            bytes(0x02, 0, 0, 0, 0x06, 0, 0, 0, 0x05),
        )
        val event = NrealProtocol.parseMcuPacket(raw)!!.asButtonEvent()

        assertEquals(ButtonEvent(physical = 0x02, virtual = NrealProtocol.BUTTON_BRIGHTNESS_UP, value = 5), event)
    }

    @Test
    fun foreignReportsAreRejected() {
        assertNull(NrealProtocol.parseMcuPacket(ByteArray(64)))
        assertNull(NrealProtocol.parseMcuPacket(NrealProtocol.imuStreamCommand(true)))
        assertNull(NrealProtocol.parseImuSample(ByteArray(64)))
    }

    @Test
    fun firmwareTextStopsAtTheTerminator() {
        val text = "07.1.02.208".toByteArray(Charsets.US_ASCII)
        val raw = NrealProtocol.buildMcuPacket(NrealProtocol.MCU_R_MCU_FW_VERSION, bytes(0) + text + bytes(0, 0x41))

        assertEquals("07.1.02.208", NrealProtocol.parseMcuPacket(raw)!!.payloadText())
    }

    @Test
    fun imuSampleIsScaledByMultiplierOverDivisor() {
        val raw = ByteArray(64)
        raw[0] = 0x01
        raw[1] = 0x02
        // timestamp 1_000_000 ns
        raw[4] = 0x40; raw[5] = 0x42; raw[6] = 0x0F
        // gyro: multiplier 2, divisor 4 -> scale 0.5
        raw[12] = 2
        raw[14] = 4
        // gyro x = +100, y = -100, z = 0x7FFFFF (max positive 24 bit)
        raw[18] = 100
        raw[21] = 0x9C.toByte(); raw[22] = 0xFF.toByte(); raw[23] = 0xFF.toByte()
        raw[24] = 0xFF.toByte(); raw[25] = 0xFF.toByte(); raw[26] = 0x7F
        // accel: multiplier 1, divisor 16384; z = 16384 -> 1 g
        raw[27] = 1
        raw[29] = 0x00; raw[30] = 0x40
        raw[39] = 0x00; raw[40] = 0x40

        val sample = NrealProtocol.parseImuSample(raw)!!

        assertEquals(1_000_000L, sample.timestampNs)
        assertEquals(50f, sample.gyroX, 1e-4f)
        assertEquals(-50f, sample.gyroY, 1e-4f)
        assertEquals(8388607f * 0.5f, sample.gyroZ, 1f)
        assertEquals(0f, sample.accelX, 1e-6f)
        assertEquals(1f, sample.accelZ, 1e-6f)
    }

    @Test
    fun imuSampleWithZeroDivisorIsDropped() {
        val raw = ByteArray(64)
        raw[0] = 0x01
        raw[1] = 0x02
        assertNull(NrealProtocol.parseImuSample(raw))
    }

    @Test
    fun headRatesUseTheGlassesAxes() {
        val sample = ImuSample(0, gyroX = 90f, gyroY = 0f, gyroZ = 180f, accelX = 0f, accelY = 0f, accelZ = 1f)

        assertEquals(Math.PI.toFloat(), sample.yawRate, 1e-5f)
        assertEquals(-(Math.PI / 2).toFloat(), sample.pitchRate, 1e-5f)
    }

    @Test
    fun interfacesDependOnTheModel() {
        assertEquals(4, NrealProtocol.mcuInterfaceId(NrealProtocol.PID_AIR))
        assertEquals(3, NrealProtocol.imuInterfaceId(NrealProtocol.PID_AIR))
        assertEquals(0, NrealProtocol.mcuInterfaceId(NrealProtocol.PID_AIR_2_ULTRA))
        assertEquals(2, NrealProtocol.imuInterfaceId(NrealProtocol.PID_AIR_2_ULTRA))
    }

    @Test
    fun displayModeCodesMatchTheFirmware() {
        assertEquals(0x0B, GlassesDisplayMode.MIRROR_120.code)
        assertEquals(0x09, GlassesDisplayMode.SBS_90.code)
        assertEquals(GlassesDisplayMode.MIRROR_72, GlassesDisplayMode.fromCode(0x05))
        assertNull(GlassesDisplayMode.fromCode(0x02))
    }

    @Test
    fun pickTakesTheFastestModeNotAboveTheRequest() {
        assertEquals(GlassesDisplayMode.MIRROR_120, GlassesDisplayMode.pick(sideBySide = false, refreshRate = 120))
        assertEquals(GlassesDisplayMode.MIRROR_90, GlassesDisplayMode.pick(sideBySide = false, refreshRate = 100))
        assertEquals(GlassesDisplayMode.MIRROR_60, GlassesDisplayMode.pick(sideBySide = false, refreshRate = 30))
        // Side-by-side tops out at 90 Hz on this hardware.
        assertEquals(GlassesDisplayMode.SBS_90, GlassesDisplayMode.pick(sideBySide = true, refreshRate = 120))
        assertEquals(GlassesDisplayMode.SBS_72, GlassesDisplayMode.pick(sideBySide = true, refreshRate = 72))
    }

    @Test
    fun refreshRateListsAreSortedPerLayout() {
        assertEquals(listOf(60, 72, 90, 120), GlassesDisplayMode.refreshRates(sideBySide = false))
        assertEquals(listOf(60, 72, 90), GlassesDisplayMode.refreshRates(sideBySide = true))
    }
}
