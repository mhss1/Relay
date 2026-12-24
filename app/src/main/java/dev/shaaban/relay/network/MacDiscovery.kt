package dev.shaaban.relay.network

import android.content.Context
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.Inet4Address
import dev.shaaban.relay.RelayConstants
import dev.shaaban.relay.RelayLog
import dev.shaaban.relay.appEnvironment

/** Finds Relay Macs advertised over Bonjour so a changed Mac address is picked up. Callbacks run on the main thread. */
class MacDiscovery(context: Context, private val log: RelayLog, private val onFound: (deviceId: String, host: String, port: Int) -> Unit) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val executor = context.mainExecutor
    private val watchers = mutableMapOf<String, NsdManager.ServiceInfoCallback>()
    private var listener: NsdManager.DiscoveryListener? = null

    fun start() {
        if (listener != null) return
        val discovery = DiscoveryListener()
        listener = discovery
        try {
            nsd.discoverServices(appEnvironment.bonjourServiceType, NsdManager.PROTOCOL_DNS_SD, null as Network?, executor, discovery)
        } catch (e: RuntimeException) {
            log.write("Mac discovery could not start: ${e.message}")
            listener = null
        }
    }

    fun stop() {
        val discovery = listener ?: return
        listener = null
        watchers.values.forEach { runCatching { nsd.unregisterServiceInfoCallback(it) } }
        watchers.clear()
        runCatching { nsd.stopServiceDiscovery(discovery) }
    }

    private fun watch(service: NsdServiceInfo) {
        val name = service.serviceName
        if (name in watchers) return
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceUpdated(info: NsdServiceInfo) = report(info)
            override fun onServiceLost() = Unit
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                log.write("Mac discovery address watch failed: $errorCode")
                watchers.remove(name)
            }
            override fun onServiceInfoCallbackUnregistered() = Unit
        }
        watchers[name] = callback
        runCatching { nsd.registerServiceInfoCallback(service, executor, callback) }.onFailure {
            log.write("Mac discovery address watch could not start: ${it.message}")
            watchers.remove(name)
        }
    }

    private fun unwatch(name: String) {
        watchers.remove(name)?.let { runCatching { nsd.unregisterServiceInfoCallback(it) } }
    }

    private fun report(info: NsdServiceInfo) {
        val deviceId = info.attributes[RelayConstants.BONJOUR_DEVICE_ID_KEY]?.decodeToString() ?: return
        val address = info.hostAddresses.firstOrNull { it is Inet4Address } ?: info.hostAddresses.firstOrNull() ?: return
        val host = address.hostAddress ?: return
        onFound(deviceId, host, info.port)
    }

    private inner class DiscoveryListener : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            log.write("Mac discovery failed: $errorCode")
            if (listener === this) listener = null
        }
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        override fun onServiceFound(service: NsdServiceInfo) = watch(service)
        override fun onServiceLost(service: NsdServiceInfo) = unwatch(service.serviceName)
    }
}
