package dev.shaaban.relay.settings

import android.content.Context
import androidx.core.content.edit

private const val PREFERENCES = "relay_settings"
private const val KEY_ENABLED = "enabled"
private const val KEY_EXCLUDED_DOMAINS = "excluded_domains"
private const val KEY_CONTINUE_BROWSING = "continue_browsing"
private const val KEY_CONTINUE_WATCHING = "continue_watching"

/** User preferences for the connection. Pairing and keys are kept in ProtectedStorage instead. */
class RelaySettings(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    /** Whether the user wants Relay running. Survives reboots and app updates. */
    var enabled: Boolean
        get() = preferences.getBoolean(KEY_ENABLED, false)
        set(value) = preferences.edit { putBoolean(KEY_ENABLED, value) }

    /** A link copied on the Mac shows a notification. */
    var continueBrowsing: Boolean
        get() = preferences.getBoolean(KEY_CONTINUE_BROWSING, true)
        set(value) = preferences.edit { putBoolean(KEY_CONTINUE_BROWSING, value) }

    /** A YouTube link copied on the Mac shows a notification that opens it in the YouTube app. */
    var continueWatching: Boolean
        get() = preferences.getBoolean(KEY_CONTINUE_WATCHING, true)
        set(value) = preferences.edit { putBoolean(KEY_CONTINUE_WATCHING, value) }

    /** Sites whose copied links never produce a suggestion. */
    var excludedDomains: List<String>
        get() = preferences.getStringSet(KEY_EXCLUDED_DOMAINS, emptySet()).orEmpty().sorted()
        set(value) = preferences.edit { putStringSet(KEY_EXCLUDED_DOMAINS, value.toSet()) }
}
