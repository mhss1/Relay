package dev.shaaban.relay

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import dev.shaaban.relay.connection.RelayService
import dev.shaaban.relay.handoff.HandoffNotifications
import dev.shaaban.relay.handoff.isYouTubeUrl
import dev.shaaban.relay.platform.PhoneClipboard
import dev.shaaban.relay.protocol.normalizeDomain
import dev.shaaban.relay.settings.RelaySettings
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

class OtpDeliveryUpdate(val id: String, val delivery: OtpDelivery)

/**
 * Owns the phone's [RelayNode] for the whole process and exposes its state to the UI.
 * The node runs while [RelayService] does. Main thread only.
 */
class RelayRuntime(
    private val context: Context,
    crypto: RelayCrypto,
    storage: RelayStorage,
    bluetooth: BleRadio,
    private val log: RelayLog,
    private val settings: RelaySettings,
    private val clipboard: PhoneClipboard,
    private val notifications: HandoffNotifications,
) : RelayListener {

    val node = RelayNode(RelayRole.PHONE, deviceName(), crypto, storage, bluetooth, listener = this, log)

    var status by mutableStateOf(node.status)
        private set

    var running by mutableStateOf(false)
        private set

    var excludedDomains by mutableStateOf(settings.excludedDomains)
        private set

    private var continueBrowsingState by mutableStateOf(settings.continueBrowsing)
    var continueBrowsing: Boolean
        get() = continueBrowsingState
        set(value) {
            continueBrowsingState = value
            settings.continueBrowsing = value
        }

    private var continueWatchingState by mutableStateOf(settings.continueWatching)
    var continueWatching: Boolean
        get() = continueWatchingState
        set(value) {
            continueWatchingState = value
            settings.continueWatching = value
        }

    /** Called with every status change; used by the service to start and stop discovery. */
    var statusObserver: ((RelayStatus) -> Unit)? = null

    private val _otpDeliveries = MutableSharedFlow<OtpDeliveryUpdate>(extraBufferCapacity = 16)
    val otpDeliveries: SharedFlow<OtpDeliveryUpdate> = _otpDeliveries

    val enabled: Boolean get() = settings.enabled

    init {
        node.setExcludedDomains(excludedDomains)
    }

    /** Called by [RelayService] only. */
    fun start() {
        if (running) return
        running = true
        node.start()
    }

    /** Called by [RelayService] only. */
    fun stop() {
        if (!running) return
        running = false
        node.stop()
    }

    fun startService(): Boolean = try {
        ContextCompat.startForegroundService(context, Intent(context, RelayService::class.java))
        true
    } catch (e: RuntimeException) {
        log.write("Service could not start: ${e.message}")
        false
    }

    /** Restarts the service if the user left Relay on but the system stopped it. */
    fun resumeIfEnabled() {
        if (settings.enabled && !running) startService()
    }

    fun pause() {
        settings.enabled = false
        context.stopService(Intent(context, RelayService::class.java))
    }

    fun excludeDomain(input: String) {
        val domain = normalizeDomain(input)
        if (domain.isBlank() || domain in excludedDomains) return
        saveExcludedDomains(excludedDomains + domain)
    }

    fun includeDomain(domain: String) = saveExcludedDomains(excludedDomains - domain)

    override fun onStatus(status: RelayStatus) {
        this.status = status
        statusObserver?.invoke(status)
    }

    override fun onClipboard(text: String) {
        clipboard.write(text)
    }

    override fun onOtpDelivery(id: String, delivery: OtpDelivery) {
        _otpDeliveries.tryEmit(OtpDeliveryUpdate(id, delivery))
    }

    override fun onOpenUrl(url: String, title: String) = Unit

    override fun onCandidate(candidate: RelayCandidate) {
        val enabled = if (isYouTubeUrl(candidate.url)) continueWatching else continueBrowsing
        if (enabled) notifications.show(candidate)
    }

    private fun saveExcludedDomains(domains: List<String>) {
        excludedDomains = domains.sorted()
        settings.excludedDomains = domains
        node.setExcludedDomains(domains)
    }

    private fun deviceName(): String =
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL
}
