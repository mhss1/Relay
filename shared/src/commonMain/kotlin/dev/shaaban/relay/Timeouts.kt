package dev.shaaban.relay

import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

internal val HANDSHAKE_TIMEOUT = 10.seconds

/** Pairing waits for a person to compare the codes on both screens. */
internal val PAIRING_TIMEOUT = 2.minutes

/** The Mac pings this often, so a healthy link is never idle for [IDLE_TIMEOUT]. */
internal val PING_INTERVAL = 25.seconds
internal val IDLE_TIMEOUT = 60.seconds

/** Deadline for one LAN write. Bluetooth has its own per-chunk deadline instead. */
internal val SEND_TIMEOUT = 10.seconds

/** How often a waiting OTP is resent until the Mac acknowledges it. */
internal val OTP_RETRY_INTERVAL = 5.seconds
