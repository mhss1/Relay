package dev.shaaban.relay.connection

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import dev.shaaban.relay.MainActivity
import dev.shaaban.relay.R
import dev.shaaban.relay.RelayLog
import dev.shaaban.relay.RelayRuntime
import dev.shaaban.relay.notifications.NotificationChannels
import dev.shaaban.relay.notifications.NotificationIds
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Restarts the service after a reboot or an app update when the user left Relay enabled.
 * If Android doesn't allow starting it from the background, asks the user to open the app instead.
 */
class RecoveryReceiver : BroadcastReceiver(), KoinComponent {
    private val relay: RelayRuntime by inject()
    private val log: RelayLog by inject()

    override fun onReceive(context: Context, intent: Intent) {
        val reason = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> "reboot"
            Intent.ACTION_MY_PACKAGE_REPLACED -> "app update"
            else -> return
        }
        log.write("Restarting after $reason")

        if (!relay.enabled || relay.startService()) return
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return

        val open = PendingIntent.getActivity(context, 2, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, NotificationChannels.RECOVERY)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Resume Relay")
            .setContentText("Open Relay to reconnect to your Mac")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(NotificationIds.RECOVERY, notification)
    }
}
