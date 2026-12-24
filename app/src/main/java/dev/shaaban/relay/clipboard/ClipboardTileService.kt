package dev.shaaban.relay.clipboard

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import dev.shaaban.relay.RelayRuntime
import dev.shaaban.relay.platform.PhoneClipboard
import org.koin.android.ext.android.inject

/** Quick Settings tile that sends the phone's clipboard to the Mac. */
class ClipboardTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            subtitle = "Send to Mac"
            updateTile()
        }
    }

    override fun onClick() {
        val intent = Intent(this, SendClipboardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pending = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        unlockAndRun { startActivityAndCollapse(pending) }
    }
}

/** Android only lets the focused app read the clipboard, so the tile opens this invisible activity to do it. */
class SendClipboardActivity : Activity() {
    private val relay: RelayRuntime by inject()
    private val clipboard: PhoneClipboard by inject()
    private var handled = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || handled) return
        handled = true

        relay.resumeIfEnabled()
        relay.node.sendClipboard(clipboard.read())
        Toast.makeText(this, relay.status.message, Toast.LENGTH_SHORT).show()

        finish()
    }
}
