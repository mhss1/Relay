package dev.shaaban.relay.sync

import dev.shaaban.relay.OTP_RETRY_INTERVAL
import dev.shaaban.relay.OtpDelivery
import dev.shaaban.relay.RelayListener
import dev.shaaban.relay.protocol.OTP_CODE_LENGTH
import dev.shaaban.relay.protocol.OtpAck
import dev.shaaban.relay.protocol.OtpClipboard
import dev.shaaban.relay.protocol.isValidId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

private const val MIN_OTP_TTL = 15_000L
private const val MAX_OTP_TTL = 300_000L
private const val MAX_CLOCK_SKEW = 60_000L
/** How long the Mac remembers a handled OTP after it expires, so a resent copy is acknowledged without copying it again. */
private const val HANDLED_OTP_GRACE = 60_000L
private const val MAX_HANDLED_OTPS = 128

/**
 * One-time codes sent from the phone to the Mac's clipboard.
 * - Phone: only the latest OTP waits, in memory only. It is resent until the Mac acknowledges it or it expires.
 * - Mac: copies each OTP once and acknowledges every copy it receives.
 * An OTP replaces the outgoing clipboard so an older clipboard can't overwrite it during reconnection.
 */
internal class OtpSync(
    private val clipboard: ClipboardSync,
    private val listener: RelayListener,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val deliver: suspend (OtpClipboard) -> Unit,
) {
    private var waiting: OtpClipboard? = null
    private var waitingSince = 0L
    private var retry: Job? = null
    private val handled = linkedMapOf<String, HandledOtp>()

    /** Phone: the OTP to resend on a new session. */
    fun pending(now: Long): OtpClipboard? = waiting?.takeIf { it.expiresAt > now }

    /** Phone: a clipboard copied before the waiting OTP was sent is older than it and must not replace it. */
    fun outdates(clipboardObservedAt: Long): Boolean = waiting != null && clipboardObservedAt <= waitingSince

    fun send(id: String, code: String, ttlMillis: Long) {
        require(isValidId(id) && isValidCode(code)) { "Invalid OTP" }
        require(ttlMillis in MIN_OTP_TTL..MAX_OTP_TTL) { "Invalid OTP delivery window" }
        cancel(OtpDelivery.REPLACED)
        clipboard.forget()

        val now = clock()
        val otp = OtpClipboard(id, code, now + ttlMillis)
        waiting = otp
        waitingSince = now
        listener.onOtpDelivery(id, OtpDelivery.WAITING)
        retry = scope.launch { resendUntilAcknowledged() }
    }

    fun cancel(delivery: OtpDelivery = OtpDelivery.CANCELLED) {
        val previous = waiting
        waiting = null
        retry?.cancel()
        retry = null
        previous?.let { listener.onOtpDelivery(it.id, delivery) }
    }

    /** Phone: the Mac's answer for the waiting OTP. */
    fun acknowledge(ack: OtpAck) {
        val otp = waiting ?: return
        if (otp.id != ack.id) return
        cancel(
            when {
                otp.expiresAt <= clock() -> OtpDelivery.EXPIRED
                ack.copied -> OtpDelivery.COPIED
                else -> OtpDelivery.REJECTED
            },
        )
    }

    /** Mac: copies a new OTP. Returns the acknowledgement to send, or null for an expired OTP. */
    fun receive(otp: OtpClipboard): OtpAck? {
        require(isValidId(otp.id) && isValidCode(otp.code)) { "Invalid OTP" }
        val now = clock()
        if (otp.expiresAt <= now || otp.expiresAt > now + MAX_OTP_TTL + MAX_CLOCK_SKEW) return null

        handled.entries.removeAll { it.value.forgetAt <= now }
        val copied = handled[otp.id]?.copied ?: copy(otp)
        return OtpAck(otp.id, copied)
    }

    fun clear() {
        cancel()
        handled.clear()
    }

    private fun copy(otp: OtpClipboard): Boolean {
        clipboard.forget()
        val copied = listener.onOtpClipboard(otp.code)
        if (handled.size >= MAX_HANDLED_OTPS) handled.remove(handled.keys.first())
        handled[otp.id] = HandledOtp(forgetAt = otp.expiresAt + HANDLED_OTP_GRACE, copied)
        return copied
    }

    private suspend fun resendUntilAcknowledged() {
        while (true) {
            val otp = waiting ?: return
            if (otp.expiresAt <= clock()) {
                cancel(OtpDelivery.EXPIRED)
                return
            }
            deliver(otp)
            delay(minOf(OTP_RETRY_INTERVAL.inWholeMilliseconds, otp.expiresAt - clock()).coerceAtLeast(1).milliseconds)
        }
    }

    private fun isValidCode(code: String) = code.length in OTP_CODE_LENGTH && code.all { it in '0'..'9' || it in 'A'..'Z' || it in 'a'..'z' }

    private class HandledOtp(val forgetAt: Long, val copied: Boolean)
}
