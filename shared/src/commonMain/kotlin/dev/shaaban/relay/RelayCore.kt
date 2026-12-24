package dev.shaaban.relay

import dev.shaaban.relay.link.LanEndpoint
import dev.shaaban.relay.link.Link
import dev.shaaban.relay.link.LinkKind
import dev.shaaban.relay.link.label
import dev.shaaban.relay.pairing.Pairing
import dev.shaaban.relay.pairing.PairingFlow
import dev.shaaban.relay.pairing.PairingProtocol
import dev.shaaban.relay.pairing.PeerStore
import dev.shaaban.relay.protocol.ClipboardText
import dev.shaaban.relay.protocol.Envelope
import dev.shaaban.relay.protocol.EnvelopeCipher
import dev.shaaban.relay.protocol.Kind
import dev.shaaban.relay.protocol.MAX_NAME_LENGTH
import dev.shaaban.relay.protocol.MAX_TEXT_BYTES
import dev.shaaban.relay.protocol.OpenUrl
import dev.shaaban.relay.protocol.OpenUrlAck
import dev.shaaban.relay.protocol.OtpClipboard
import dev.shaaban.relay.protocol.PROTOCOL_VERSION
import dev.shaaban.relay.protocol.decode
import dev.shaaban.relay.protocol.encode
import dev.shaaban.relay.protocol.isWebUrl
import dev.shaaban.relay.protocol.normalizeDomain
import dev.shaaban.relay.protocol.utf8Size
import dev.shaaban.relay.session.ActiveSessions
import dev.shaaban.relay.session.Handshake
import dev.shaaban.relay.session.SecureSession
import dev.shaaban.relay.sync.ClipboardSync
import dev.shaaban.relay.sync.OtpSync
import dev.shaaban.relay.sync.Outbox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Everything that happens over a connection, independent of Wi-Fi or Bluetooth. [RelayNode] hands it every new link.
 *
 * - [run] authenticates a link (pairing first if needed), then serves it until it closes or goes silent.
 * - The public methods send the clipboard, links and OTPs on the preferred link, or keep them until one exists.
 * - Incoming messages are passed to the [RelayListener], and every change is reported as a [RelayStatus].
 *
 * Confined to [scope]'s single-threaded dispatcher.
 */
internal class RelayCore(
    private val role: RelayRole,
    deviceName: String,
    private val crypto: RelayCrypto,
    private val store: PeerStore,
    private val listener: RelayListener,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val onBluetoothNeeded: (Boolean) -> Unit,
    private val log: RelayLog,
    signingDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val localName = deviceName.trim().take(MAX_NAME_LENGTH).ifEmpty { role.name.lowercase() }
    private val cipher = EnvelopeCipher(crypto)
    private val handshake = Handshake(crypto, cipher, store.deviceId, signingDispatcher)
    private val pairing = PairingFlow(
        role, localName, crypto, PairingProtocol(crypto, cipher, store.deviceId, localName, signingDispatcher), store, clock,
    )
    private val sessions = ActiveSessions()
    private val clipboard = ClipboardSync(crypto)
    private val outbox = Outbox(store, crypto)
    private val otps = OtpSync(clipboard, listener, scope, clock) { otp ->
        sessions.preferred?.let { session -> sendSafely(session) { session.send(Kind.OTP, otp.encode()) } }
    }

    /** Links still in their handshake. */
    private var handshakes = 0
    private var message = ""
    private var lastStatus: RelayStatus? = null
    private var expiryJob: Job? = null

    val status: RelayStatus
        get() = RelayStatus(
            paired = store.pairing != null,
            peerName = pairing.peer?.peerName.orEmpty(),
            connection = connection(),
            pendingLinks = outbox.size,
            message = message,
            pairingCode = pairing.code,
            updateHint = updateHint(),
        )

    /** Phone: the Mac to look for on the network. */
    val macId: String?
        get() = if (role == RelayRole.PHONE) store.pairing?.peerId ?: pairing.invitedMacId else null

    fun start() {
        scheduleExpiry()
        updateBluetooth()
        publish()
    }

    // region Connections

    /** Authenticates [link], then serves it until it closes. Returns when the link is gone. */
    suspend fun run(link: Link) {
        val session = establishOrNull(link) ?: return
        log.write("${link.kind.label} connected")

        val connectedAt = clock()
        var reason = "closed by the other device"
        try {
            attach(session)
            serve(session)
        } catch (e: CancellationException) {
            reason = "connection cancelled: ${e.describe()}"
            throw e
        } catch (e: Exception) {
            reason = e.describe()
        } finally {
            detach(session)
            link.close()
            val duration = ((clock() - connectedAt) / 1000).seconds
            log.write("${link.kind.label} disconnected after $duration: ${session.closeReason ?: reason}")
        }
    }

    fun closeLinks(reason: String, kind: LinkKind? = null) = sessions.close(reason, kind)

    /** Runs the handshake, pairing first if needed. Returns null, with the link closed, if it fails. */
    private suspend fun establishOrNull(link: Link): SecureSession? {
        val name = link.kind.label
        handshakes++
        publish()

        val timeout = if (pairing.waitsForUser()) PAIRING_TIMEOUT else HANDSHAKE_TIMEOUT
        var failure = "handshake timed out"
        var cancelled = false
        val session = try {
            withTimeoutOrNull(timeout) { establish(link) }?.also(::checkStillPaired)
        } catch (e: CancellationException) {
            cancelled = true
            link.close()
            throw e
        } catch (e: Exception) {
            failure = e.describe()
            null
        } finally {
            handshakes--
            if (cancelled) publish()
        }

        if (session == null) {
            log.write("$name link rejected: $failure")
            link.close()
            publish()
        }
        return session
    }

    private fun checkStillPaired(session: SecureSession) =
        check(store.pairing?.key.contentEquals(session.peer.key)) { "Pairing was removed" }

    private suspend fun establish(link: Link): SecureSession = when (role) {
        RelayRole.PHONE -> handshake.initiate(link, store.pairing ?: pairWithInvitation(link))
        RelayRole.MAC -> respondAsMac(link)
    }

    /**
     * Mac: the phone's first message is either a HELLO from a known phone, sealed with its handshake key,
     * or a pairing request from a new phone, sealed with the invitation key. A pairing request is answered
     * and the loop waits for that phone's HELLO on the same link.
     */
    private suspend fun respondAsMac(link: Link): SecureSession {
        while (true) {
            val bytes = link.receive() ?: error("Link closed")
            val known = pairing.peer
            val hello = known?.let { handshake.openHello(it, bytes) }
            if (known != null && hello != null) {
                pairing.awaitConfirmation()
                return handshake.respond(link, known, hello)
            }

            // Not a HELLO from the known phone: with an invitation shown, it may be a pairing request.
            val answer = pairing.accept(bytes)
            answer.newPhone?.let { report("${it.peerName} wants to pair") }
            link.send(answer.response)
        }
    }

    /** Mac: authenticated sessions heartbeat with PING, so a dead link is noticed within [IDLE_TIMEOUT]. */
    private suspend fun serve(session: SecureSession) = coroutineScope {
        val heartbeat = if (role == RelayRole.MAC) launch { sendPings(session) } else null

        while (true) {
            val incoming = session.receive(IDLE_TIMEOUT) ?: break
            handle(session, incoming)
        }

        heartbeat?.cancel()
    }

    private suspend fun sendPings(session: SecureSession) {
        while (true) {
            delay(PING_INTERVAL)
            try {
                session.send(Kind.PING)
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                // A cancelled socket write must also end the receive side of this session.
                throw IllegalStateException("heartbeat send cancelled", e)
            }
        }
    }

    private suspend fun attach(session: SecureSession) {
        sessions.add(session)
        pairing.sessionStarted()
        message = ""
        updateBluetooth()
        publish()

        if (sessions.preferred === session) syncTo(session)
    }

    private fun detach(session: SecureSession) {
        val wasPreferred = sessions.preferred === session
        if (!sessions.remove(session)) return
        // Whatever was waiting goes out on the link that is left.
        if (wasPreferred) sessions.preferred?.let { next -> scope.launch { sendSafely(next) { syncTo(next) } } }
        updateBluetooth()
        publish()
    }

    /** Bluetooth is only a fallback: it runs while paired without a Wi-Fi link. */
    private fun updateBluetooth() = onBluetoothNeeded(store.pairing != null && !sessions.hasLan)

    // endregion

    // region Pairing

    fun createInvitation(endpoint: String): String = pairing.createInvitation(endpoint)

    /** Mac: the user compared the codes. Nothing is stored and no session starts for a new phone before this. */
    fun confirmPairing(accept: Boolean) {
        val phone = pairing.confirm(accept) ?: return
        message = if (accept) "Paired with ${phone.peerName}" else "Pairing declined"
        updateBluetooth()
        publish()
    }

    /** Phone: returns the Mac's address to connect to. */
    fun acceptInvitation(text: String): LanEndpoint {
        val invitation = pairing.acceptInvitation(text)
        report("Connecting to ${invitation.name}…")
        return checkNotNull(LanEndpoint.parse(invitation.endpoint))
    }

    fun unpair() {
        otps.clear()
        pairing.forget()
        closeLinks("unpaired")
        sessions.clear()
        clipboard.clear()
        expiryJob?.cancel()
        message = "Pairing removed"
        updateBluetooth()
        publish()
    }

    private suspend fun pairWithInvitation(link: Link): Pairing {
        check(pairing.hasInvitation) { "Not paired" }
        val mac = try {
            pairing.pair(link)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            report(e.message ?: "Pairing failed")
            throw e
        }
        message = "Confirm the code on ${mac.peerName}"
        updateBluetooth()
        publish()
        return mac
    }

    // endregion

    // region Sending

    fun sendClipboard(text: String) {
        require(text.isNotBlank()) { "The clipboard has no text" }
        require(text.utf8Size() <= MAX_TEXT_BYTES) { "Clipboard text is larger than 32 KB" }
        checkNotNull(store.pairing) { "Pair your devices first" }

        otps.cancel()
        deliver(Kind.CLIPBOARD, clipboard.prepare(text, clock()).encode())
        report(if (sessions.preferred != null) "Clipboard sent" else "Clipboard will be sent when the connection returns")
    }

    fun sendOtp(id: String, code: String, ttlMillis: Long) {
        check(role == RelayRole.PHONE && store.pairing != null) { "Pair your Mac first" }
        otps.send(id, code, ttlMillis)
    }

    fun cancelOtp() = otps.cancel()

    fun openOnPeer(url: String, title: String) {
        require(isWebUrl(url)) { "Only web links can be opened" }
        val openUrl = outbox.add(url, title, clock())
        deliver(Kind.OPEN_URL, openUrl.encode())
        scheduleExpiry()
        report(if (sessions.preferred != null) "Sending link…" else "Link queued until the connection returns")
    }

    fun dismissCandidate(id: String) = clipboard.dismiss(id)

    fun setExcludedDomains(domains: List<String>) {
        clipboard.excludedDomains = domains.map(::normalizeDomain).filter { it.isNotBlank() }.toSet()
    }

    /** Sends on the preferred link now; anything not acknowledged is sent again by [syncTo] on the next link. */
    private fun deliver(kind: Kind, payload: ByteArray) {
        val session = sessions.preferred ?: return
        scope.launch { sendSafely(session) { session.send(kind, payload) } }
    }

    /** Everything still waiting: the latest clipboard, unacknowledged links and the waiting OTP. */
    private suspend fun syncTo(session: SecureSession) {
        val now = clock()
        clipboard.pending(now).forEach { session.send(Kind.CLIPBOARD, it.encode()) }
        outbox.pending(now).forEach { session.send(Kind.OPEN_URL, it.encode()) }
        otps.pending(now)?.let { session.send(Kind.OTP, it.encode()) }
    }

    /** A failed send closes the session; its link reconnects and [syncTo] resends. */
    private suspend fun sendSafely(session: SecureSession, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            session.close("send cancelled: ${e.describe()}")
        } catch (e: Exception) {
            session.close("send failed: ${e.describe()}")
        }
    }

    /** Drops queued links that expired before they could be delivered. */
    private fun scheduleExpiry() {
        expiryJob?.cancel()
        val next = outbox.nextExpiry() ?: return

        expiryJob = scope.launch {
            delay((next - clock()).coerceAtLeast(0))
            if (outbox.dropExpired(clock())) report("A link expired before it could be delivered")
            scheduleExpiry()
        }
    }

    // endregion

    // region Receiving

    private suspend fun handle(session: SecureSession, incoming: Envelope) {
        when (incoming.kind) {
            Kind.CLIPBOARD -> receiveClipboard(incoming.payload.decode())
            Kind.OPEN_URL -> receiveOpenUrl(session, incoming.payload.decode())
            Kind.OPEN_URL_ACK -> receiveOpenUrlAck(incoming.payload.decode())
            Kind.OTP -> receiveOtp(session, incoming.payload.decode())
            Kind.OTP_ACK -> if (role == RelayRole.PHONE) otps.acknowledge(incoming.payload.decode())
            Kind.PING -> session.send(Kind.PONG)
            Kind.PONG, Kind.UNKNOWN -> Unit
            else -> error("Unexpected ${incoming.kind}")
        }
    }

    private fun receiveClipboard(copied: ClipboardText) {
        val now = clock()
        // Reconnection can replay the Mac's older clipboard. It must not cancel a newer waiting OTP.
        if (otps.outdates(copied.observedAt)) return
        if (!clipboard.receive(copied, now)) return

        otps.cancel()
        listener.onClipboard(copied.text)
        clipboard.copiedLink(copied, now)?.let(listener::onCandidate)
    }

    private suspend fun receiveOtp(session: SecureSession, otp: OtpClipboard) {
        check(role == RelayRole.MAC) { "OTPs can only be sent to the Mac" }
        otps.receive(otp)?.let { ack -> session.send(Kind.OTP_ACK, ack.encode()) }
    }

    private suspend fun receiveOpenUrl(session: SecureSession, openUrl: OpenUrl) {
        if (outbox.markReceived(openUrl, clock())) listener.onOpenUrl(openUrl.url, openUrl.title)
        session.send(Kind.OPEN_URL_ACK, OpenUrlAck(openUrl.id).encode())
    }

    private fun receiveOpenUrlAck(ack: OpenUrlAck) {
        if (!outbox.acknowledge(ack.id)) return

        scheduleExpiry()
        report("Link opened on ${store.pairing?.peerName.orEmpty()}")
    }

    // endregion

    // region Status

    fun report(text: String) {
        message = text
        publish()
    }

    private fun connection(): Connection = when {
        store.pairing == null -> if (pairing.inProgress) Connection.PAIRING else Connection.UNPAIRED
        sessions.hasLan -> Connection.LAN
        !sessions.isEmpty() -> Connection.BLUETOOTH
        handshakes > 0 -> Connection.CONNECTING
        else -> Connection.OFFLINE
    }

    private fun updateHint(): String {
        val session = sessions.preferred ?: return ""
        return when {
            session.peerVersion > PROTOCOL_VERSION -> "Update Relay on this ${if (role == RelayRole.MAC) "Mac" else "phone"}"
            session.peerVersion < PROTOCOL_VERSION -> "Update Relay on ${session.peer.peerName}"
            else -> ""
        }
    }

    /** Tells the listener, only when something changed. */
    private fun publish() {
        val current = status
        if (current == lastStatus) return
        lastStatus = current
        listener.onStatus(current)
    }

    // endregion
}

private fun Throwable.describe(): String {
    val detail = message ?: this::class.simpleName ?: "error"
    val type = this::class.simpleName ?: "error"
    val causeDetail = cause?.let { "${it.message ?: "error"} [${it::class.simpleName}]" }
    return "$detail [$type]${causeDetail?.let { "; caused by $it" }.orEmpty()}"
}
