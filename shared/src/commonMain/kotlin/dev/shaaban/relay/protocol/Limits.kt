package dev.shaaban.relay.protocol

import dev.shaaban.relay.RelayConstants
import dev.shaaban.relay.otp.OtpRules

/** Sizes checked on every message received from the other device. */

internal const val MAX_ENVELOPE_BYTES = 65_536
internal const val MAX_TEXT_BYTES = RelayConstants.MAX_CLIPBOARD_BYTES
internal const val MAX_URL_LENGTH = 8_192
internal const val MAX_TITLE_LENGTH = 256
internal const val MAX_NAME_LENGTH = 80
internal const val MAX_IDENTITY_KEY_BYTES = 128

internal const val KEY_BYTES = 32
internal const val CHALLENGE_BYTES = 32
internal const val KEM_PUBLIC_KEY_BYTES = 1_184
internal const val KEM_CIPHERTEXT_BYTES = 1_088

internal val OTP_CODE_LENGTH = OtpRules.CODE_LENGTH
