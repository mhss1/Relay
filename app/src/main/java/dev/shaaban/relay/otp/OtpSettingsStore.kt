package dev.shaaban.relay.otp

import android.content.Context
import androidx.core.content.edit
import dev.shaaban.relay.RelayLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private const val PREFERENCES = "relay_otp"
private const val KEY_SETTINGS = "settings"

/** [OtpSettings] as one JSON value in shared preferences. Invalid or missing values fall back to the defaults. */
class OtpSettingsStore(context: Context, private val log: RelayLog) {
    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pending = Channel<OtpSettings>(Channel.CONFLATED)

    init {
        scope.launch {
            for (settings in pending) {
                try {
                    write(settings)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    log.write("OTP settings could not be saved (${e.javaClass.simpleName})")
                }
            }
        }
    }

    fun read(): OtpSettings = try {
        decode(JSONObject(preferences.getString(KEY_SETTINGS, null) ?: "{}"))
    } catch (_: Exception) {
        OtpSettings()
    }

    /** Writes in the background; only the latest value is written. */
    fun save(settings: OtpSettings) {
        pending.trySend(settings)
    }

    fun write(settings: OtpSettings) {
        OtpDetector(settings.rules) // Throws for rules that can't be compiled.
        preferences.edit { putString(KEY_SETTINGS, encode(settings).toString()) }
    }

    private fun decode(json: JSONObject): OtpSettings {
        val defaults = OtpSettings()
        val minLength = json.optInt("minLength", defaults.rules.minLength).coerceIn(OtpRules.CODE_LENGTH)
        val settings = OtpSettings(
            enabled = json.optBoolean("enabled", defaults.enabled),
            packages = json.optJSONArray("packages")?.strings()?.toSet() ?: defaults.packages,
            copyToPhone = json.optBoolean("copyToPhone", defaults.copyToPhone),
            sendToMac = json.optBoolean("sendToMac", defaults.sendToMac),
            deliverySeconds = json.optInt("deliverySeconds", defaults.deliverySeconds).coerceIn(OtpSettings.DELIVERY_SECONDS),
            rules = OtpRules(
                sensitive = json.phrases("sensitive") ?: defaults.rules.sensitive,
                ignored = json.phrases("ignored") ?: defaults.rules.ignored,
                cleanup = json.phrases("cleanup") ?: defaults.rules.cleanup,
                minLength = minLength,
                maxLength = json.optInt("maxLength", defaults.rules.maxLength).coerceIn(OtpRules.CODE_LENGTH).coerceAtLeast(minLength),
                alphanumeric = json.optBoolean("alphanumeric", defaults.rules.alphanumeric),
            ),
        )
        OtpDetector(settings.rules) // Throws for rules that can't be compiled, so the defaults are used instead.
        return settings
    }

    private fun encode(settings: OtpSettings) = JSONObject().apply {
        put("enabled", settings.enabled)
        put("packages", JSONArray(settings.packages.sorted()))
        put("copyToPhone", settings.copyToPhone)
        put("sendToMac", settings.sendToMac)
        put("deliverySeconds", settings.deliverySeconds)
        put("minLength", settings.rules.minLength)
        put("maxLength", settings.rules.maxLength)
        put("alphanumeric", settings.rules.alphanumeric)
        put("sensitive", settings.rules.sensitive.toJson())
        put("ignored", settings.rules.ignored.toJson())
        put("cleanup", settings.rules.cleanup.toJson())
    }

    private fun JSONArray.strings(): List<String> = (0 until length()).map(::getString)

    private fun JSONObject.phrases(key: String): List<OtpPhrase>? = optJSONArray(key)?.let { array ->
        (0 until minOf(array.length(), OtpRules.MAX_PHRASES)).map { index ->
            val phrase = array.getJSONObject(index)
            OtpPhrase(phrase.getString("text"), phrase.optBoolean("regex"))
        }
    }

    private fun List<OtpPhrase>.toJson() = JSONArray().apply {
        forEach { put(JSONObject().put("text", it.text).put("regex", it.regex)) }
    }
}
