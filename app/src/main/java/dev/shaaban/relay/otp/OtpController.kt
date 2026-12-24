package dev.shaaban.relay.otp

import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.shaaban.relay.OtpDelivery
import dev.shaaban.relay.RelayRuntime
import dev.shaaban.relay.platform.PhoneClipboard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.UUID

/** The same message from the same app within this window is handled only once. */
private const val DUPLICATE_WINDOW_MILLIS = 120_000L
private const val MAX_REMEMBERED_MESSAGES = 128
private const val MAX_QUEUED_NOTIFICATIONS = 32

/**
 * Turns notifications from the selected apps into copied codes: detects the code, copies it on the phone
 * and sends it to the Mac. Shared by the UI and the notification listener. Main thread only.
 */
class OtpController(
    private val relay: RelayRuntime,
    private val settingsStore: OtpSettingsStore,
    private val testNotification: OtpTestNotification,
    private val clipboard: PhoneClipboard,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notifications = Channel<OtpNotificationText>(MAX_QUEUED_NOTIFICATIONS)
    private val recentMessages = linkedMapOf<String, Long>()

    var settings by mutableStateOf(settingsStore.read())
        private set
    private var detector = OtpDetector(settings.rules)

    var listenerConnected by mutableStateOf(false)
        private set

    /** What the listener is doing, shown in the settings. */
    var diagnostic by mutableStateOf("Waiting for a notification from a selected app")
        private set

    /** The outcome of the last code. */
    var lastResult by mutableStateOf("")
        private set

    init {
        scope.launch { relay.otpDeliveries.collect { onDelivery(it.delivery) } }
        scope.launch { for (notification in notifications) process(notification) }
    }

    fun save(value: OtpSettings) {
        val previous = settings
        if (value.rules != previous.rules) detector = OtpDetector(value.rules)
        settings = value
        settingsStore.save(value)

        if (!value.enabled || !value.sendToMac || previous.packages != value.packages) relay.node.cancelOtp()
        if (!value.enabled) {
            notifications.tryReceive()
            diagnostic = "OTP detection is paused"
        }
    }

    fun connectionChanged(connected: Boolean) {
        listenerConnected = connected
        diagnostic = if (connected) "Listening to selected apps" else "Notification listener disconnected"
        if (!connected) relay.node.cancelOtp()
    }

    fun redacted() {
        diagnostic = "Android hid sensitive notification content. See notification access setup."
    }

    fun isTestNotification(extras: Bundle): Boolean = testNotification.consume(extras)

    fun postTestNotification() {
        testNotification.post()?.let { diagnostic = it }
    }

    fun posted(notification: OtpNotificationText) {
        if (!isWatched(notification)) return
        if (notifications.trySend(notification).isFailure) diagnostic = "Too many notifications arrived at once; one was skipped"
    }

    private suspend fun process(notification: OtpNotificationText) {
        val config = settings
        if (!isWatched(notification)) return
        val parser = detector
        val detection = withContext(Dispatchers.Default) { parser.detect(notification.body, notification.title) }

        // Permissions and settings may change while a message is being parsed.
        if (config != settings || !listenerConnected) return
        if (System.currentTimeMillis() - notification.postedAt > OtpLimits.NOTIFICATION_MAX_AGE_MILLIS) return
        handle(notification, detection)
    }

    private fun handle(notification: OtpNotificationText, detection: OtpDetection) {
        diagnostic = detection.explanation
        val code = detection.code ?: return
        if (!notification.test && isDuplicate(notification, detection)) return

        val copied = settings.copyToPhone && clipboard.write(code, "Relay OTP", sensitive = true)
        lastResult = if (copied) "Code copied to phone" else "Code detected"
        if (settings.sendToMac) deliver(code)
    }

    /** Some apps post the same message more than once, e.g. when updating a notification. */
    private fun isDuplicate(notification: OtpNotificationText, detection: OtpDetection): Boolean {
        val now = System.currentTimeMillis()
        recentMessages.entries.removeAll { now - it.value >= DUPLICATE_WINDOW_MILLIS }

        val message = notification.packageName + "\n" + detection.candidates.joinToString { it.code } + "\n" + notification.body
        val hash = MessageDigest.getInstance("SHA-256").digest(message.toByteArray()).joinToString("") { "%02x".format(it) }
        if (hash in recentMessages) return true

        if (recentMessages.size >= MAX_REMEMBERED_MESSAGES) recentMessages.remove(recentMessages.keys.first())
        recentMessages[hash] = now
        return false
    }

    private fun deliver(code: String) {
        if (!relay.enabled || !relay.running) {
            onDelivery(OtpDelivery.CANCELLED)
            return
        }
        if (!relay.node.sendOtp(UUID.randomUUID().toString(), code, settings.deliverySeconds * 1_000L)) onDelivery(OtpDelivery.REJECTED)
    }

    private fun onDelivery(delivery: OtpDelivery) {
        lastResult = when (delivery) {
            OtpDelivery.COPIED -> "Code copied on Mac"
            OtpDelivery.WAITING -> "Waiting for Mac"
            OtpDelivery.REJECTED -> "Mac clipboard sync is disabled or the clipboard write failed"
            OtpDelivery.EXPIRED -> "Mac delivery window expired"
            OtpDelivery.REPLACED -> "A newer code replaced the waiting code"
            OtpDelivery.CANCELLED -> "Mac delivery cancelled"
        }
    }

    private fun isWatched(notification: OtpNotificationText) =
        settings.enabled && (notification.test || notification.packageName in settings.packages)
}
