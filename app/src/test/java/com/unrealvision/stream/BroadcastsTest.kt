package com.unrealvision.stream

import java.net.Inet4Address
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BroadcastsTest {

    private fun ip(text: String): InetAddress = InetAddress.getByName(text)

    @Test
    fun directedBroadcastSetsTheHostBits() {
        assertEquals(ip("192.168.42.255"), Broadcasts.directed(ip("192.168.42.129") as Inet4Address, 24))
        assertEquals(ip("10.0.15.255"), Broadcasts.directed(ip("10.0.12.7") as Inet4Address, 22))
        assertNull(Broadcasts.directed(ip("10.12.0.5") as Inet4Address, 32))
        assertNull(Broadcasts.directed(ip("10.12.0.5") as Inet4Address, 31))
    }

    @Test
    fun everyIpv4NetworkGetsItsBroadcastIncludingUsbTethering() {
        val targets = Broadcasts.targets(
            listOf(
                Broadcasts.Address("wlan0", ip("192.168.1.37"), 24, ip("192.168.1.255")),
                // Android does not always report the broadcast address of the tethering interface.
                Broadcasts.Address("rndis0", ip("192.168.42.129"), 24, null),
                Broadcasts.Address("wlan0", ip("fe80::1"), 64, null),
                Broadcasts.Address("rmnet_data0", ip("10.12.0.5"), 32, null),
                Broadcasts.Address("wlan1", ip("192.168.1.38"), 24, ip("192.168.1.255")),
            ),
        )
        assertEquals(listOf(ip("255.255.255.255"), ip("192.168.1.255"), ip("192.168.42.255")), targets)
    }
}
