package dev.shaaban.relay.otp

import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import androidx.core.app.NotificationCompat
import dev.shaaban.relay.R
import dev.shaaban.relay.notifications.NotificationChannels
import dev.shaaban.relay.notifications.NotificationIds
import java.util.UUID

private const val EXTRA_NONCE = "relay_otp_test"
private const val TIMEOUT_MILLIS = 60_000L

/**
 * A notification from Relay itself with a sample code, to check the listener end to end.
 * Relay ignores its own notifications except this one, recognized by a single-use nonce.
 */
class OtpTestNotification(private val context: Context) {
    private var nonce: String? = null

    /** Returns why it could not be posted, or null on success. */
    fun post(): String? {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return "Allow Relay notifications in Android settings to post a test"

        val nonce = UUID.randomUUID().toString()
        this.nonce = nonce
        val notification = NotificationCompat.Builder(context, NotificationChannels.OTP_TEST)
            .setSmallIcon(R.drawable.ic_clipboard)
            .setContentTitle("Relay OTP test")
            .setContentText("Your verification code is 990123. This is a test.")
            .addExtras(Bundle().apply { putString(EXTRA_NONCE, nonce) })
            .setTimeoutAfter(TIMEOUT_MILLIS)
            .build()
        return try {
            manager.notify(NotificationIds.OTP_TEST, notification)
            null
        } catch (_: SecurityException) {
            "Allow Relay notifications to post a test"
        }
    }

    /** True once for the notification posted last. */
    fun consume(extras: Bundle): Boolean {
        val received = extras.getString(EXTRA_NONCE) ?: return false
        if (received != nonce) return false
        nonce = null
        return true
    }
}
