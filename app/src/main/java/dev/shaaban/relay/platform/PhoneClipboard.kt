package dev.shaaban.relay.platform

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle

class PhoneClipboard(private val context: Context) {
    private val manager = context.getSystemService(ClipboardManager::class.java)

    /** Returns false if Android refused the write. */
    fun write(text: String, label: String = "Relay", sensitive: Boolean = false): Boolean = try {
        val clip = ClipData.newPlainText(label, text)
        if (sensitive) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        manager.setPrimaryClip(clip)
        true
    } catch (_: RuntimeException) {
        false
    }

    /** Android only lets the app in focus read the clipboard; returns an empty string otherwise. */
    fun read(): String =
        manager.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()
            .orEmpty()
}
