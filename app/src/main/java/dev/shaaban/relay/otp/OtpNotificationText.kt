package dev.shaaban.relay.otp

data class OtpNotificationText(val packageName: String, val title: String, val body: String, val postedAt: Long, val test: Boolean = false)

data class OtpNotificationContent(val title: String, val body: String, val messageTimestamp: Long?)
