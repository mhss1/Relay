package dev.shaaban.relay.otp

data class OtpSettings(
    val enabled: Boolean = false,
    /** Only notifications from these apps are read. */
    val packages: Set<String> = emptySet(),
    val copyToPhone: Boolean = true,
    val sendToMac: Boolean = true,
    val deliverySeconds: Int = 60,
    val rules: OtpRules = OtpRules(),
) {
    companion object {
        val DELIVERY_SECONDS = 15..300
    }
}

internal object OtpLimits {
    /** Older notifications are ignored: their codes have probably been used or expired. */
    const val NOTIFICATION_MAX_AGE_MILLIS = 120_000L
    const val MAX_TITLE_LENGTH = 256
    const val MAX_MESSAGE_LENGTH = 4_096
}
