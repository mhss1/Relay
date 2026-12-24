package dev.shaaban.relay.session

import dev.shaaban.relay.link.Link
import dev.shaaban.relay.link.LinkKind
import dev.shaaban.relay.pairing.Pairing
import dev.shaaban.relay.protocol.Kind
import dev.shaaban.relay.protocol.Envelope
import dev.shaaban.relay.protocol.EnvelopeCipher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration

internal class IdleLinkException(timeout: Duration) : Exception("no traffic for $timeout")
internal class SendLinkException(kind: Kind, timeout: Duration) : Exception("sending $kind timed out after $timeout")

private val CLOSED = ByteArray(0)

/** An authenticated link. Envelopes carry a strictly increasing sequence bound to this session. */
internal class SecureSession(
    val link: Link,
    private val id: String,
    private val localId: String,
    val peer: Pairing,
    private val key: ByteArray,
    private val cipher: EnvelopeCipher,
    private var nextSequence: Long,
    private var lastReceived: Long,
    val peerVersion: Int,
) {
    private val sendLock = Mutex()

    val kind: LinkKind get() = link.kind

    var closeReason: String? = null
        private set

    fun close(reason: String) {
        if (closeReason == null) closeReason = reason
        link.close()
    }

    suspend fun send(kind: Kind, payload: ByteArray = ByteArray(0)) {
        val completed = withTimeoutOrNull(link.sendTimeout) {
            sendLock.withLock { link.send(cipher.seal(Envelope(localId, peer.peerId, id, nextSequence++, kind, payload), key)) }
            true
        }
        if (completed == null) throw SendLinkException(kind, link.sendTimeout)
    }

    /** Returns null when the link closes; throws [IdleLinkException] after [idleTimeout] without traffic. */
    suspend fun receive(idleTimeout: Duration): Envelope? {
        val bytes = withTimeoutOrNull(idleTimeout) { link.receive() ?: CLOSED } ?: throw IdleLinkException(idleTimeout)
        if (bytes === CLOSED) return null

        val envelope = cipher.open(bytes, key)
        require(envelope.senderId == peer.peerId && envelope.recipientId == localId && envelope.sessionId == id) { "Envelope from another session" }
        require(envelope.sequence > lastReceived) { "Replayed envelope" }
        lastReceived = envelope.sequence
        return envelope
    }
}
