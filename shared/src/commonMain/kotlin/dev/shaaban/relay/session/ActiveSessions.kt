package dev.shaaban.relay.session

import dev.shaaban.relay.link.LinkKind
import dev.shaaban.relay.link.label

/** The authenticated links to the peer: at most one per transport. Wi-Fi is preferred over Bluetooth. */
internal class ActiveSessions {
    private val sessions = mutableListOf<SecureSession>()

    /** The session to send on. */
    val preferred: SecureSession? get() = sessions.lastOrNull { it.kind == LinkKind.LAN } ?: sessions.lastOrNull()

    val hasLan: Boolean get() = sessions.any { it.kind == LinkKind.LAN }

    fun isEmpty(): Boolean = sessions.isEmpty()

    /** Adds [session] and closes the ones it replaces: an older one of the same kind, and on Wi-Fi also Bluetooth. */
    fun add(session: SecureSession) {
        val replaced = sessions.filter { it.kind == session.kind || session.kind == LinkKind.LAN }
        sessions.removeAll(replaced)
        replaced.forEach { it.close("replaced by a newer ${session.kind.label} link") }
        sessions += session
    }

    /** Returns false if [session] was already removed. */
    fun remove(session: SecureSession): Boolean = sessions.remove(session)

    /** Closes the sessions of [kind], or all of them. Each is removed when its link finishes. */
    fun close(reason: String, kind: LinkKind? = null) {
        sessions.filter { kind == null || it.kind == kind }.forEach { it.close(reason) }
    }

    fun clear() = sessions.clear()
}
