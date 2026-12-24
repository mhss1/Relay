package dev.shaaban.relay.link

import kotlin.time.Duration

internal enum class LinkKind { LAN, BLE }

internal val LinkKind.label: String
    get() = if (this == LinkKind.LAN) "Wi-Fi" else "Bluetooth"

/** A bidirectional, ordered stream of opaque envelopes. */
internal interface Link {
    val kind: LinkKind

    /** Deadline for writing one envelope. */
    val sendTimeout: Duration

    /** Returns null once the link is closed. */
    suspend fun receive(): ByteArray?

    /** Throws if the link is closed. */
    suspend fun send(envelope: ByteArray)

    fun close()
}
