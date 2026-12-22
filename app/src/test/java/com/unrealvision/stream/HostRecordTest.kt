package com.unrealvision.stream

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostRecordTest {

    @Test
    fun aRecordSurvivesStorage() {
        val record = HostRecord(
            id = "101112131415161718191a1b1c1d1e1f", name = "Игровой | ПК", address = "192.168.1.20",
            controlPort = 49501, flags = 7, sealed = true, secret = ByteArray(60) { it.toByte() },
        )
        val decoded = HostRecord.decode(record.id, record.encode())!!

        assertEquals(record.name, decoded.name)
        assertEquals(record.address, decoded.address)
        assertEquals(49501, decoded.controlPort)
        assertEquals(7, decoded.flags)
        assertTrue(decoded.sealed)
        assertArrayEquals(record.secret, decoded.secret)
        assertEquals(HostInfo(record.id, record.name, record.address, 49501, 7), decoded.toHostInfo())
    }

    @Test
    fun damagedOrForeignRecordsAreSkipped() {
        assertNull(HostRecord.decode("aa", ""))
        assertNull(HostRecord.decode("aa", "2|eA==|1.2.3.4|1|0|k|AA=="))
        assertNull(HostRecord.decode("aa", "1|eA==|1.2.3.4|notaport|0|k|AA=="))
        assertNull(HostRecord.decode("aa", "1|eA==|1.2.3.4|1|0|k|%%%"))
        assertNull(HostRecord.decode("aa", "1|eA==|1.2.3.4|1|0"))
    }
}
