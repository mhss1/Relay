package dev.shaaban.relay.handoff

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import dev.shaaban.relay.R
import dev.shaaban.relay.RelayCandidate
import dev.shaaban.relay.notifications.NotificationChannels
import dev.shaaban.relay.notifications.NotificationIds

internal const val EXTRA_ID = "id"
internal const val EXTRA_URL = "url"
internal const val EXTRA_EXPIRES = "expires"

internal const val YOUTUBE_PACKAGE = "com.google.android.youtube"
internal val YOUTUBE_HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be")

internal fun isYouTubeUrl(url: String) = url.toUri().host?.lowercase() in YOUTUBE_HOSTS

/** Shows links copied on the Mac. Notifications pop up without sound or vibration. */
class HandoffNotifications(private val context: Context) {

    fun show(candidate: RelayCandidate) {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return

        val remaining = candidate.expiresAtMillis - System.currentTimeMillis()
        if (remaining <= 0) return

        val url = candidate.url
        val title = if (isYouTubeUrl(url)) "Continue watching" else "Link copied on your Mac"
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = Intent(context, OpenCandidateActivity::class.java)
            .putExtra(EXTRA_ID, candidate.id)
            .putExtra(EXTRA_URL, url)
            .putExtra(EXTRA_EXPIRES, candidate.expiresAtMillis)
        val dismiss = Intent(context, DismissCandidateReceiver::class.java).putExtra(EXTRA_ID, candidate.id)

        val notification = NotificationCompat.Builder(context, NotificationChannels.HANDOFF)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(url)
            .setSubText(url.toUri().host.orEmpty().removePrefix("www."))
            .setContentIntent(PendingIntent.getActivity(context, NotificationIds.COPIED_LINK, open, flags))
            .setDeleteIntent(PendingIntent.getBroadcast(context, NotificationIds.COPIED_LINK, dismiss, flags))
            .setAutoCancel(true)
            .setTimeoutAfter(remaining)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(NotificationIds.COPIED_LINK, notification)
    }
}
