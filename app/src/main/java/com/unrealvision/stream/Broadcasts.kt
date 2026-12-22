package com.unrealvision.stream

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * Where discovery requests go: the limited broadcast and the directed broadcast of every IPv4
 * network the phone is on. The directed ones matter when the phone is only on USB tethering: the
 * limited broadcast follows the default route, which may not be the USB link.
 */
object Broadcasts {
    /** One IPv4 or IPv6 address of a network interface. */
    class Address(val interfaceName: String, val address: InetAddress, val prefixLength: Int, val broadcast: InetAddress?)

    val LIMITED: InetAddress = InetAddress.getByAddress(byteArrayOf(-1, -1, -1, -1))

    /** The directed broadcast address of [address]/[prefixLength]; null for /31 and /32. */
    fun directed(address: Inet4Address, prefixLength: Int): Inet4Address? {
        if (prefixLength !in 0..30) return null
        val raw = address.address
        val ip = LeReader.getU32(raw.reversedArray(), 0)
        val hostBits = if (prefixLength == 0) -1 else (1 shl (32 - prefixLength)) - 1
        val broadcast = ip or hostBits
        val bytes = byteArrayOf((broadcast ushr 24).toByte(), (broadcast ushr 16).toByte(), (broadcast ushr 8).toByte(), broadcast.toByte())
        return InetAddress.getByAddress(bytes) as Inet4Address
    }

    /** The limited broadcast first, then each network's broadcast once. */
    fun targets(addresses: List<Address>): List<InetAddress> {
        val out = LinkedHashSet<InetAddress>()
        out.add(LIMITED)
        for (a in addresses) {
            val ip = a.address as? Inet4Address ?: continue
            if (ip.isLoopbackAddress) continue
            val broadcast = a.broadcast as? Inet4Address ?: directed(ip, a.prefixLength) ?: continue
            out.add(broadcast)
        }
        return out.toList()
    }

    /** The addresses of the phone's interfaces that are up, loopback excluded. */
    fun local(): List<Address> {
        val out = ArrayList<Address>()
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        } catch (e: Exception) {
            emptyList()
        }
        for (ni in interfaces) {
            try {
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) {
                    val address = ia.address ?: continue
                    out.add(Address(ni.name, address, ia.networkPrefixLength.toInt(), ia.broadcast))
                }
            } catch (e: Exception) {
                // An interface that went away while being listed.
            }
        }
        return out
    }
}
