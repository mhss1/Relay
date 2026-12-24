package dev.shaaban.relay

/** Values the Android and Mac apps must agree on. */
object RelayConstants {
    const val BONJOUR_DEVICE_ID_KEY = "deviceId"

    const val MAX_CLIPBOARD_BYTES = 32_768

    /** How long a pairing QR code works. */
    const val INVITATION_LIFETIME_SECONDS = 120
}
