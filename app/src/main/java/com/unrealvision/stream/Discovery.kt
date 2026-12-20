package com.unrealvision.stream

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/**
 * Finds Unreal Vision hosts on the local networks, Wi-Fi and USB tethering alike.
 *
 * While scanning, a UVLD request goes out every second to the limited broadcast, to the directed
 * broadcast of every network the phone is on and to any address the user typed; replies and the
 * hosts' own announcements (every 2 s, to port 49500) are reported. Call from the main thread.
 */
class Discovery(context: Context) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var scan: Scan? = null

    /** Starts (or restarts) scanning; [onHost] runs on the main thread for each new or changed host. */
    fun scan(extraAddresses: List<String> = emptyList(), onHost: (HostInfo) -> Unit) {
        stop()
        scan = Scan(extraAddresses, onHost).also { it.start() }
    }

    fun stop() {
        scan?.finish()
        scan = null
    }

    private inner class Scan(private val extra: List<String>, private val onHost: (HostInfo) -> Unit) : Thread("uvlink-discovery") {
        @Volatile private var running = true
        @Volatile private var socket: DatagramSocket? = null
        private val known = HashMap<String, HostInfo>() // main thread
        private val multicastLock: WifiManager.MulticastLock? = try {
            appContext.getSystemService(WifiManager::class.java)?.createMulticastLock("UnrealVision:discovery")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: RuntimeException) {
            null
        }

        fun finish() {
            running = false
            socket?.close()
            try {
                multicastLock?.release()
            } catch (e: RuntimeException) {
                // Already released.
            }
        }

        override fun run() {
            val s = open() ?: return
            socket = s
            if (!running) {
                s.close()
                return
            }
            val buffer = ByteArray(1500)
            val packet = DatagramPacket(buffer, buffer.size)
            val request = UvProtocol.discoveryRequest()
            var nextSend = 0L
            try {
                while (running) {
                    val now = SystemClock.elapsedRealtime()
                    if (now >= nextSend) {
                        send(s, request)
                        nextSend = now + SEND_INTERVAL_MS
                    }
                    packet.length = buffer.size
                    try {
                        s.receive(packet)
                    } catch (e: SocketTimeoutException) {
                        continue
                    }
                    val address = packet.address?.hostAddress ?: continue
                    val host = UvProtocol.parseDiscoveryReply(buffer, packet.length, address) ?: continue
                    main.post { report(host) }
                }
            } catch (e: IOException) {
                if (running) Log.w(TAG, "discovery stopped", e)
            } finally {
                s.close()
            }
        }

        private fun report(host: HostInfo) {
            if (!running || known[host.id] == host) return
            known[host.id] = host
            onHost(host)
        }

        /** Port 49500 to hear announcements too; any port if another app holds it. */
        private fun open(): DatagramSocket? {
            return try {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    soTimeout = RECEIVE_TICK_MS
                    bind(InetSocketAddress(UvProtocol.DISCOVERY_PORT))
                }
            } catch (e: IOException) {
                try {
                    DatagramSocket().apply {
                        broadcast = true
                        soTimeout = RECEIVE_TICK_MS
                    }
                } catch (e2: IOException) {
                    Log.w(TAG, "no socket for discovery", e2)
                    null
                }
            }
        }

        private fun send(s: DatagramSocket, request: ByteArray) {
            val targets = ArrayList<InetAddress>(Broadcasts.targets(Broadcasts.local()))
            for (name in extra) {
                try {
                    targets.add(InetAddress.getByName(name.trim()))
                } catch (e: IOException) {
                    // A typed address that does not resolve.
                }
            }
            for (target in targets) {
                try {
                    s.send(DatagramPacket(request, request.size, target, UvProtocol.DISCOVERY_PORT))
                } catch (e: IOException) {
                    // No route on this network right now (e.g. the limited broadcast without Wi-Fi).
                } catch (e: SecurityException) {
                    return
                }
            }
        }
    }

    private companion object {
        const val TAG = "UvLink"
        const val SEND_INTERVAL_MS = 1000L
        const val RECEIVE_TICK_MS = 250
    }
}
