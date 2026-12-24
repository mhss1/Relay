package dev.shaaban.relay.sharing

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import dev.shaaban.relay.RelayRuntime
import org.koin.android.ext.android.inject

/** Share target: opens a shared link on the Mac, or sends other text to its clipboard. */
class ShareActivity : Activity() {
    private val relay: RelayRuntime by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = sharedText()
        val message = when {
            text.isEmpty() -> "There is no text to send"
            !relay.status.paired -> "Pair your Mac in Relay first"
            else -> {
                relay.resumeIfEnabled()
                send(text)
                relay.status.message
            }
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun sharedText(): String {
        val text = intent.takeIf { it.action == Intent.ACTION_SEND }
            ?.getCharSequenceExtra(Intent.EXTRA_TEXT)
            ?.toString()
            .orEmpty()
        return withoutChromePageLink(text)
    }

    private fun send(text: String) {
        val link = linkOrNull(text)
        if (link != null) {
            relay.node.openOnPeer(link, intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty())
        } else {
            relay.node.sendClipboard(text)
        }
    }
}
