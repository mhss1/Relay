package dev.shaaban.relay.notifications

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.shaaban.relay.otp.OtpController
import dev.shaaban.relay.otp.OtpLimits
import dev.shaaban.relay.otp.OtpNotificationContent
import dev.shaaban.relay.otp.OtpNotificationText
import org.koin.android.ext.android.inject

/** What Android hands over instead of the text when it hides sensitive notification content. */
private val REDACTED_TEXTS = setOf(
    "Sensitive notification content hidden",
    "تم إخفاء المحتوى الحساس في الإشعار",
)

/** Ongoing, summary and service notifications never carry a fresh code. */
private const val SKIPPED_FLAGS = Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_ONGOING_EVENT

/** Reads notifications from the apps the user selected. No inbox or SMS access; text is read only after the allowlist check. */
class RelayNotificationListener : NotificationListenerService() {
    private val otp: OtpController by inject()

    override fun onListenerConnected() {
        super.onListenerConnected()
        otp.connectionChanged(true)
    }

    override fun onListenerDisconnected() {
        otp.connectionChanged(false)
        if (accessGranted(this)) requestRebind(ComponentName(this, RelayNotificationListener::class.java))
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        otp.connectionChanged(false)
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val settings = otp.settings
        if (!settings.enabled) return

        val own = sbn.packageName == packageName
        val test = own && otp.isTestNotification(sbn.notification.extras)
        if (!test && (own || sbn.packageName !in settings.packages)) return

        val notification = sbn.notification
        if (notification.flags and SKIPPED_FLAGS != 0) return

        val now = System.currentTimeMillis()
        if (now - sbn.postTime !in 0..OtpLimits.NOTIFICATION_MAX_AGE_MILLIS) return

        val text = extractNotificationText(notification) ?: return
        if (text.body.trim() in REDACTED_TEXTS) {
            otp.redacted()
            return
        }

        val timestamp = text.messageTimestamp?.takeIf { it > 0 } ?: sbn.postTime
        if (now - timestamp !in 0..OtpLimits.NOTIFICATION_MAX_AGE_MILLIS) return
        otp.posted(OtpNotificationText(sbn.packageName, text.title, text.body, timestamp, test))
    }

    companion object {
        fun accessGranted(context: Context): Boolean =
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

        /** The newest message only: each MessagingStyle message is independent, so old ones are never mixed in. */
        fun extractNotificationText(notification: Notification): OtpNotificationContent? {
            val extras = notification.extras
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().take(OtpLimits.MAX_TITLE_LENGTH)
            val latest = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)?.messages?.maxByOrNull { it.timestamp }
            if (latest != null && latest.text.isNullOrBlank()) return null

            val body = latest?.text?.toString()?.takeIf { it.isNotBlank() }
                ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.takeIf { it.isNotBlank() }
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.takeIf { it.isNotBlank() }
                ?: extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.lastOrNull()?.toString()?.takeIf { it.isNotBlank() }
                ?: return null
            return OtpNotificationContent(title, body.take(OtpLimits.MAX_MESSAGE_LENGTH), latest?.timestamp)
        }
    }
}
