package dev.shaaban.relay.handoff

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.core.net.toUri
import dev.shaaban.relay.RelayNode
import org.koin.android.ext.android.inject
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** Tapping a handoff notification: opens its link, in the YouTube app when it is a video. */
class OpenCandidateActivity : Activity() {
    private val node: RelayNode by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val id = intent.getStringExtra(EXTRA_ID)
        val url = intent.getStringExtra(EXTRA_URL)?.toUri()
        val expired = intent.getLongExtra(EXTRA_EXPIRES, 0) <= System.currentTimeMillis()
        id?.let(node::dismissCandidate)

        when {
            url == null || url.scheme !in setOf("http", "https") -> Unit
            expired -> Toast.makeText(this, "This suggestion has expired", Toast.LENGTH_SHORT).show()
            else -> open(url)
        }

        finish()
    }

    private fun open(url: Uri) {
        val view = Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE)

        if (url.host?.lowercase() in YOUTUBE_HOSTS) {
            view.setPackage(YOUTUBE_PACKAGE)
            if (view.resolveActivity(packageManager) == null) view.setPackage(null)
        }

        runCatching { startActivity(view) }
            .onFailure { Toast.makeText(this, "No app can open this link", Toast.LENGTH_SHORT).show() }
    }
}

/** Swiping a handoff notification away: the same link is not suggested again. */
class DismissCandidateReceiver : BroadcastReceiver(), KoinComponent {
    private val node: RelayNode by inject()

    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra(EXTRA_ID)?.let(node::dismissCandidate)
    }
}
