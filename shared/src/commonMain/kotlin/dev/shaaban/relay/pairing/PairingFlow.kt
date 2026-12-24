package dev.shaaban.relay.pairing

import dev.shaaban.relay.RelayCrypto
import dev.shaaban.relay.RelayRole
import dev.shaaban.relay.link.LanEndpoint
import dev.shaaban.relay.link.Link
import dev.shaaban.relay.protocol.CHALLENGE_BYTES
import dev.shaaban.relay.protocol.randomId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

/**
 * Pairing a new phone, from the QR code to the user's confirmation. [PairingProtocol] is the exchange itself;
 * this keeps the state around it:
 * - Mac: the invitation shown as a QR code, then the phone that answered it until the user compares the codes.
 * - Phone: the scanned invitation, then the code to compare until the first session starts.
 */
internal class PairingFlow(
    private val role: RelayRole,
    private val localName: String,
    private val crypto: RelayCrypto,
    private val protocol: PairingProtocol,
    private val store: PeerStore,
    private val clock: () -> Long,
) {
    class Answer(val response: ByteArray, val newPhone: Pairing?)

    private class UnconfirmedPairing(val pairing: Pairing, val code: String) {
        val decision = CompletableDeferred<Boolean>()
    }

    private var invitation: PairingInvitation? = null
    private var unconfirmed: UnconfirmedPairing? = null
    private var phoneCode = ""

    /** The paired device, or on the Mac the phone waiting for the user to confirm it. */
    val peer: Pairing? get() = store.pairing ?: unconfirmed?.pairing

    /** Phone: a scanned invitation is waiting to be used. */
    val hasInvitation: Boolean get() = invitation != null

    /** Phone: the Mac being paired with, before it is stored. */
    val invitedMacId: String? get() = invitation?.deviceId

    /** The six digits both screens show while a new pairing waits for the user; empty otherwise. */
    val code: String get() = unconfirmed?.code ?: phoneCode

    /** Not paired yet, but pairing has started. */
    val inProgress: Boolean get() = store.pairing == null && (unconfirmed != null || (role == RelayRole.PHONE && invitation != null))

    /** A handshake now may have to wait for a person to compare the codes. */
    fun waitsForUser(): Boolean =
        unconfirmed != null || phoneCode.isNotEmpty() || (store.pairing == null && invitation?.isExpired(clock()) == false)

    /** Mac: a new single-use invitation for the QR code. Any phone still waiting for confirmation is declined. */
    fun createInvitation(endpoint: String): String {
        check(role == RelayRole.MAC) { "Only the Mac creates invitations" }
        check(store.pairing == null) { "Unpair the current phone first" }

        val created = PairingInvitation.create(
            store.deviceId,
            localName,
            crypto.randomId(),
            crypto.randomBytes(CHALLENGE_BYTES),
            clock(),
            endpoint,
            crypto.identityPublicKey(),
        )
        decide(false)
        invitation = created
        return created.encode()
    }

    /** Mac: the shown invitation, unless it expired. */
    fun activeInvitation(): PairingInvitation? = invitation?.takeUnless { it.isExpired(clock()) }

    /** Mac: answers a phone's pairing request. The phone is remembered, but not stored, until the user confirms. */
    suspend fun accept(request: ByteArray): Answer {
        val invitation = checkNotNull(activeInvitation()) { "No active invitation" }
        val existing = peer
        val accepted = protocol.accept(request, invitation, existing, clock())
        // Another phone may have answered while this one's signature was being checked.
        check(peer === existing) { "Already pairing with another phone" }

        val isNew = store.pairing == null && unconfirmed == null
        if (isNew) unconfirmed = UnconfirmedPairing(accepted.pairing, protocol.code(accepted.pairing, invitation))
        return Answer(accepted.response, newPhone = accepted.pairing.takeIf { isNew })
    }

    /** Mac: a new phone already holds its pairing key, but gets no session until the user confirms the code. */
    suspend fun awaitConfirmation() {
        if (store.pairing != null) return
        val waiting = unconfirmed
        check(waiting != null && waiting.decision.await()) { "Pairing was declined" }
    }

    /** Mac: the user compared the codes. Returns the phone that was waiting, or null if none was. */
    fun confirm(accept: Boolean): Pairing? {
        val pairing = unconfirmed?.pairing ?: return null
        if (accept) store.pairing = pairing
        // After Cancel the QR code stops working, so it cannot be used to ask again.
        else invitation = null
        decide(accept)
        return pairing
    }

    /** Phone: remembers a scanned invitation until pairing over it succeeds. */
    fun acceptInvitation(text: String): PairingInvitation {
        check(role == RelayRole.PHONE) { "Only the phone scans invitations" }
        check(store.pairing == null) { "Remove the paired Mac first" }

        val parsed = PairingInvitation.decode(text, clock())
        requireNotNull(LanEndpoint.parse(parsed.endpoint)) { "The invitation has no network address" }
        invitation = parsed
        return parsed
    }

    /** Phone: pairs over [link] with the scanned invitation and stores the Mac. */
    suspend fun pair(link: Link): Pairing {
        val pending = checkNotNull(invitation) { "Not paired" }
        try {
            check(!pending.isExpired(clock())) { "The invitation expired. Create a new one on your Mac." }

            val pairing = protocol.request(link, pending)
            store.pairing = pairing
            phoneCode = protocol.code(pairing, pending)
            invitation = null
            return pairing
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (pending.isExpired(clock())) invitation = null
            throw e
        }
    }

    /** Phone: the code is no longer needed once a session started, which means the Mac's user confirmed. */
    fun sessionStarted() {
        phoneCode = ""
    }

    /** Removes the pairing and anything in progress. */
    fun forget() {
        store.pairing = null
        invitation = null
        decide(false)
        phoneCode = ""
    }

    private fun decide(accept: Boolean) {
        unconfirmed?.decision?.complete(accept)
        unconfirmed = null
    }
}
