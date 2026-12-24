package dev.shaaban.relay.connection

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dev.shaaban.relay.Connection
import dev.shaaban.relay.MainActivity
import dev.shaaban.relay.R
import dev.shaaban.relay.RelayLog
import dev.shaaban.relay.RelayRuntime
import dev.shaaban.relay.RelayStatus
import dev.shaaban.relay.network.MacDiscovery
import dev.shaaban.relay.network.NetworkMonitor
import dev.shaaban.relay.notifications.NotificationChannels
import dev.shaaban.relay.notifications.NotificationIds
import dev.shaaban.relay.settings.RelaySettings
import org.koin.android.ext.android.inject

/**
 * Keeps the connection to the Mac alive while Relay is enabled. Start it with [RelayRuntime.startService].
 *
 * Android requires a notification for this service. It is posted once, silently, can be swiped away,
 * and its category can be turned off entirely without stopping the service.
 */
class RelayService : Service() {
    private val relay: RelayRuntime by inject()
    private val settings: RelaySettings by inject()
    private val log: RelayLog by inject()

    private lateinit var network: NetworkMonitor
    private lateinit var discovery: MacDiscovery

    override fun onCreate() {
        super.onCreate()
        log.write("Service created")
        startForeground(NotificationIds.SERVICE, serviceNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)

        network = NetworkMonitor(this) { available ->
            relay.node.localNetworkChanged(available)
            updateDiscovery(relay.status)
        }
        discovery = MacDiscovery(this, log) { deviceId, host, port -> relay.node.macDiscovered(deviceId, host, port) }
        relay.statusObserver = ::updateDiscovery

        relay.start()
        network.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        settings.enabled = true
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        log.write("App removed from recents")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        log.write("Service destroyed")
        relay.statusObserver = null
        discovery.stop()
        network.stop()
        relay.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Bonjour only helps while the phone is on a network but not connected to the Mac over it. */
    private fun updateDiscovery(status: RelayStatus) {
        val searching = network.available && status.connection !in listOf(Connection.LAN, Connection.UNPAIRED)
        if (searching) discovery.start() else discovery.stop()
    }

    private fun serviceNotification(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, NotificationChannels.SERVICE)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Relay is running")
            .setContentText("Swipe away, or turn off this category in settings")
            .setContentIntent(open)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }
}
