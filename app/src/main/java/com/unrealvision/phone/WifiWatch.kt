package com.unrealvision.phone

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper

/** Whether the phone is in some Wi-Fi network, with internet or without, for as long as a page asks. */
class WifiWatch(context: Context, private val changed: () -> Unit) : ConnectivityManager.NetworkCallback() {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val networks = HashSet<Network>()
    private var asked = false

    val connected: Boolean get() = networks.isNotEmpty()

    fun start() {
        val missing = asked && !connected
        asked = true
        networks.clear()
        // Asked at once: the page would say for a moment that there is none.
        @Suppress("DEPRECATION")
        for (network in manager.allNetworks) {
            if (manager.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) networks += network
        }
        val any = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        manager.registerNetworkCallback(any, this, handler)
        // Switched on in the phone's settings, while the page was away.
        if (missing && connected) changed()
    }

    fun stop() = manager.unregisterNetworkCallback(this)

    override fun onAvailable(network: Network) {
        if (networks.add(network)) changed()
    }

    override fun onLost(network: Network) {
        if (networks.remove(network)) changed()
    }
}
