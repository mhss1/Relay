package dev.shaaban.relay.pairing

import dev.shaaban.relay.RelayCrypto
import dev.shaaban.relay.link.Link
import dev.shaaban.relay.protocol.CHALLENGE_BYTES
import dev.shaaban.relay.protocol.KEM_CIPHERTEXT_BYTES
import dev.shaaban.relay.protocol.KEM_PUBLIC_KEY_BYTES
import dev.shaaban.relay.protocol.KEY_BYTES
import dev.shaaban.relay.protocol.Kind
import dev.shaaban.relay.protocol.MAX_IDENTITY_KEY_BYTES
import dev.shaaban.relay.protocol.MAX_NAME_LENGTH
import dev.shaaban.relay.protocol.PairRequest
import dev.shaaban.relay.protocol.PairResponse
import dev.shaaban.relay.protocol.EnvelopeCipher
import dev.shaaban.relay.protocol.Envelope
import dev.shaaban.relay.protocol.decode
import dev.shaaban.relay.protocol.isValidId
import dev.shaaban.relay.protocol.encode
import dev.shaaban.relay.protocol.confirmationKey
import dev.shaaban.relay.protocol.invitationKey
import dev.shaaban.relay.protocol.exchangeKey
import dev.shaaban.relay.protocol.signedContent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class AcceptedPairing(val pairing: Pairing, val response: ByteArray)

/**
 * One-time exchange of the long-term pairing key and of both devices' identity public keys.
 * - Both envelopes are sealed with a key derived from the invitation secret in the QR code and signed by their sender.
 * - The phone checks the Mac's signature against the identity key in the QR code, so only that Mac can answer.
 * - The pairing key in the response is sealed again with a key from an ephemeral ML-KEM-768 exchange, so the QR code
 *   and a recording of the exchange are not enough to recover it.
 * - The Mac does not trust the phone until its user confirms that both devices show the same [code].
 */
internal class PairingProtocol(
    private val crypto: RelayCrypto,
    private val cipher: EnvelopeCipher,
    private val localId: String,
    private val localName: String,
    /** Signing can use a hardware key and take a while, so it runs off the core's (main) thread. */
    private val signingDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {

    suspend fun request(link: Link, invitation: PairingInvitation): Pairing {
        val challenge = crypto.randomBytes(CHALLENGE_BYTES)
        val kem = crypto.kemKeyPair()
        val identityKey = crypto.identityPublicKey()
        val signature = sign(signedRequest(invitation.inviteId, localId, invitation.deviceId, challenge, localName, kem.publicKey, identityKey))
        val request = PairRequest(challenge, localName, kem.publicKey, identityKey, signature)
        val invitationKey = crypto.invitationKey(invitation.secret)
        link.send(cipher.seal(Envelope(localId, invitation.deviceId, invitation.inviteId, 0, Kind.PAIR_REQUEST, request.encode()), invitationKey))

        val envelope = cipher.open(link.receive() ?: error("The Mac closed the connection while pairing"), invitationKey)
        with(envelope) {
            require(kind == Kind.PAIR_RESPONSE && sessionId == invitation.inviteId && sequence == 0L) { "Unexpected pairing response" }
            require(senderId == invitation.deviceId && recipientId == localId) { "Pairing response from an unknown device" }
        }

        val response = envelope.payload.decode<PairResponse>()
        require(response.echo.contentEquals(challenge) && response.kemCiphertext.size == KEM_CIPHERTEXT_BYTES) { "Invalid pairing response" }
        require(response.name.length in 1..MAX_NAME_LENGTH) { "Invalid Mac name" }
        val signed = signedResponse(invitation.inviteId, invitation.deviceId, localId, request, response.sealedKey, response.name, response.kemCiphertext)
        require(verify(invitation.identityPublicKey, signed, response.signature)) { "The reply did not come from the Mac that showed the code" }

        val key = cipher.openBytes(response.sealedKey, crypto.exchangeKey(invitation.secret, crypto.kemDecapsulate(kem.privateKey, response.kemCiphertext)))
        require(key.size == KEY_BYTES) { "Invalid pairing response" }

        return Pairing(invitation.deviceId, response.name, key, peerPublicKey = invitation.identityPublicKey)
    }

    /** A repeated request from the same phone (e.g. after a lost response) receives the same key. */
    suspend fun accept(bytes: ByteArray, invitation: PairingInvitation, existing: Pairing?, now: Long): AcceptedPairing {
        require(!invitation.isExpired(now)) { "Invitation expired" }
        val invitationKey = crypto.invitationKey(invitation.secret)
        val envelope = cipher.open(bytes, invitationKey)
        require(envelope.kind == Kind.PAIR_REQUEST && envelope.sessionId == invitation.inviteId && envelope.recipientId == localId && envelope.sequence == 0L) { "Invalid pairing request" }
        require(isValidId(envelope.senderId)) { "Invalid phone id" }

        val request = envelope.payload.decode<PairRequest>()
        require(request.challenge.size == CHALLENGE_BYTES && request.name.length in 1..MAX_NAME_LENGTH) { "Invalid pairing request" }
        require(request.kemPublicKey.size == KEM_PUBLIC_KEY_BYTES && request.identityKey.size in 1..MAX_IDENTITY_KEY_BYTES) { "Invalid pairing request" }
        // Proves the sender owns the identity key and chose this ML-KEM key, so nobody can register another device's identity.
        val signed = signedRequest(invitation.inviteId, envelope.senderId, localId, request.challenge, request.name, request.kemPublicKey, request.identityKey)
        require(verify(request.identityKey, signed, request.signature)) { "Invalid pairing request" }

        val pairing = when {
            existing == null -> Pairing(envelope.senderId, request.name, crypto.randomBytes(KEY_BYTES), peerPublicKey = request.identityKey)
            existing.peerId == envelope.senderId && existing.peerPublicKey.contentEquals(request.identityKey) -> existing
            else -> error("Already pairing with another phone")
        }
        val kem = crypto.kemEncapsulate(request.kemPublicKey)
        val sealedKey = cipher.sealBytes(pairing.key, crypto.exchangeKey(invitation.secret, kem.secret))
        val signature = sign(signedResponse(invitation.inviteId, localId, envelope.senderId, request, sealedKey, localName, kem.ciphertext))
        val response = PairResponse(sealedKey, localName, request.challenge, kem.ciphertext, signature)
        val sealed = cipher.seal(Envelope(localId, envelope.senderId, invitation.inviteId, 0, Kind.PAIR_RESPONSE, response.encode()), invitationKey)
        return AcceptedPairing(pairing, sealed)
    }

    /**
     * Six digits for the user to compare on both screens. They depend on both identity keys and on the new pairing
     * key, which the Mac picks only after the phone's key is fixed.
     */
    fun code(pairing: Pairing, invitation: PairingInvitation): String {
        val onMac = invitation.deviceId == localId
        val phoneId = if (onMac) pairing.peerId else localId
        val phoneKey = if (onMac) pairing.peerPublicKey else crypto.identityPublicKey()
        val tag = crypto.hmacSha256(crypto.confirmationKey(pairing.key), signedContent(Kind.PAIR_RESPONSE, invitation.inviteId, phoneId, invitation.deviceId, phoneKey, invitation.identityPublicKey))
        val number = tag.take(4).fold(0L) { value, byte -> (value shl 8) or (byte.toLong() and 0xff) } % 1_000_000
        return number.toString().padStart(6, '0').chunked(3).joinToString(" ")
    }

    private suspend fun sign(data: ByteArray) = withContext(signingDispatcher) { crypto.sign(data) }

    private suspend fun verify(publicKey: ByteArray, data: ByteArray, signature: ByteArray) =
        withContext(signingDispatcher) { crypto.verify(publicKey, data, signature) }

    private fun signedRequest(inviteId: String, phoneId: String, macId: String, challenge: ByteArray, name: String, kemPublicKey: ByteArray, identityKey: ByteArray) =
        signedContent(Kind.PAIR_REQUEST, inviteId, phoneId, macId, challenge, name.encodeToByteArray(), kemPublicKey, identityKey)

    private fun signedResponse(inviteId: String, macId: String, phoneId: String, request: PairRequest, sealedKey: ByteArray, name: String, kemCiphertext: ByteArray) =
        signedContent(Kind.PAIR_RESPONSE, inviteId, macId, phoneId, request.challenge, request.kemPublicKey, request.identityKey, sealedKey, name.encodeToByteArray(), kemCiphertext)
}
