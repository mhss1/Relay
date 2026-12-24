package dev.shaaban.relay.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper

/** Reports when the local (Wi-Fi/Ethernet) network appears, changes or disappears. Callbacks run on the main thread. */
class NetworkMonitor(context: Context, private val onChange: (available: Boolean) -> Unit) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val selection = NetworkSelection<Network> { network -> onChange(network != null) }
    private var registered = false

    val available: Boolean get() = selection.current != null

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = selection.update(network, true)

        override fun onLost(network: Network) = selection.update(network, false)
    }

    fun start() {
        if (registered) return
        registered = true
        onChange(false)
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .build()
        connectivity.registerNetworkCallback(request, callback, Handler(Looper.getMainLooper()))
    }

    fun stop() {
        if (!registered) return
        registered = false
        selection.clear()
        runCatching { connectivity.unregisterNetworkCallback(callback) }
    }
}
