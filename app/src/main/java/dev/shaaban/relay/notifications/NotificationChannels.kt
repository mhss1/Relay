package dev.shaaban.relay.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

object NotificationChannels {
    const val SERVICE = "relay_service"
    const val HANDOFF = "relay_suggestions"
    const val RECOVERY = "relay_recovery"
    const val OTP_TEST = "relay_otp_test"

    fun create(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(SERVICE, "Background service", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) },
                NotificationChannel(HANDOFF, "Continue on this phone", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Pops up silently, without sound or vibration"
                    setSound(null, null)
                    enableVibration(false)
                },
                NotificationChannel(RECOVERY, "Resume Relay", NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(OTP_TEST, "OTP detection test", NotificationManager.IMPORTANCE_DEFAULT),
            ),
        )
    }
}

object NotificationIds {
    const val SERVICE = 10
    const val RECOVERY = 12
    const val COPIED_LINK = 21
    const val OTP_TEST = 31
}
