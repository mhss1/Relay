package dev.shaaban.relay.session

import dev.shaaban.relay.RelayCrypto
import dev.shaaban.relay.link.Link
import dev.shaaban.relay.pairing.Pairing
import dev.shaaban.relay.protocol.CHALLENGE_BYTES
import dev.shaaban.relay.protocol.Finish
import dev.shaaban.relay.protocol.Hello
import dev.shaaban.relay.protocol.KEM_CIPHERTEXT_BYTES
import dev.shaaban.relay.protocol.KEM_PUBLIC_KEY_BYTES
import dev.shaaban.relay.protocol.Kind
import dev.shaaban.relay.protocol.PROTOCOL_VERSION
import dev.shaaban.relay.protocol.Proof
import dev.shaaban.relay.protocol.EnvelopeCipher
import dev.shaaban.relay.protocol.Envelope
import dev.shaaban.relay.protocol.decode
import dev.shaaban.relay.protocol.isValidId
import dev.shaaban.relay.protocol.randomId
import dev.shaaban.relay.protocol.encode
import dev.shaaban.relay.protocol.handshakeKey
import dev.shaaban.relay.protocol.sessionKey
import dev.shaaban.relay.protocol.signedContent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Mutual authentication plus an ephemeral ML-KEM-768 exchange for the session key. The phone initiates on every new link:
 * HELLO(challenge, public key) -> PROOF(echo, challenge', ciphertext, signature) -> FINISH(echo', signature).
 * - HELLO and PROOF are sealed with a key derived from the pairing key, FINISH and everything after it with the session key.
 * - Each side also signs the session's fresh values with its identity key. The pairing key alone, e.g. copied from the
 *   other device's storage, is therefore not enough to pose as either device.
 */
internal class Handshake(
    private val crypto: RelayCrypto,
    private val cipher: EnvelopeCipher,
    private val localId: String,
    private val signingDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {

    suspend fun initiate(link: Link, pairing: Pairing): SecureSession {
        val sessionId = crypto.randomId()
        val handshakeKey = crypto.handshakeKey(pairing.key)
        val kem = crypto.kemKeyPair()
        val hello = Hello(crypto.randomBytes(CHALLENGE_BYTES), kem.publicKey, PROTOCOL_VERSION)

        link.send(seal(pairing, handshakeKey, sessionId, 0, Kind.HELLO, hello.encode()))
        val proof = expect(link, pairing, handshakeKey, sessionId, 0, Kind.PROOF).decode<Proof>()
        require(proof.echo.contentEquals(hello.challenge) && proof.challenge.size == CHALLENGE_BYTES) { "Mac failed authentication" }
        require(proof.kemCiphertext.size == KEM_CIPHERTEXT_BYTES) { "Invalid key exchange" }
        require(proof.version > 0) { "Invalid protocol version" }
        val macSigned = signed(Kind.PROOF, sessionId, pairing.peerId, localId, hello, proof.challenge, proof.kemCiphertext, proof.version)
        require(verify(pairing, macSigned, proof.signature)) { "Mac failed authentication" }

        val key = crypto.sessionKey(pairing.key, crypto.kemDecapsulate(kem.privateKey, proof.kemCiphertext), sessionId)
        val signature = sign(signed(Kind.FINISH, sessionId, localId, pairing.peerId, hello, proof.challenge, proof.kemCiphertext, proof.version))
        link.send(seal(pairing, key, sessionId, 1, Kind.FINISH, Finish(proof.challenge, signature).encode()))

        return SecureSession(link, sessionId, localId, pairing, key, cipher, nextSequence = 2, lastReceived = 0, peerVersion = proof.version)
    }

    /** Mac: the phone's HELLO, or null if [bytes] aren't sealed with this pairing's handshake key. */
    fun openHello(pairing: Pairing, bytes: ByteArray): Envelope? =
        runCatching { cipher.open(bytes, crypto.handshakeKey(pairing.key)) }.getOrNull()

    suspend fun respond(link: Link, pairing: Pairing, hello: Envelope): SecureSession {
        require(hello.kind == Kind.HELLO && hello.sequence == 0L && isValidId(hello.sessionId)) { "Unexpected hello" }
        require(hello.senderId == pairing.peerId && hello.recipientId == localId) { "Hello from an unknown device" }

        val request = hello.payload.decode<Hello>()
        require(request.challenge.size == CHALLENGE_BYTES) { "Invalid challenge" }
        require(request.kemPublicKey.size == KEM_PUBLIC_KEY_BYTES) { "Invalid key exchange" }
        require(request.version > 0) { "Invalid protocol version" }

        val kem = crypto.kemEncapsulate(request.kemPublicKey)
        val key = crypto.sessionKey(pairing.key, kem.secret, hello.sessionId)
        val own = crypto.randomBytes(CHALLENGE_BYTES)
        val signature = sign(signed(Kind.PROOF, hello.sessionId, localId, pairing.peerId, request, own, kem.ciphertext, PROTOCOL_VERSION))
        val proof = Proof(own, request.challenge, kem.ciphertext, signature, PROTOCOL_VERSION)
        link.send(seal(pairing, crypto.handshakeKey(pairing.key), hello.sessionId, 0, Kind.PROOF, proof.encode()))

        val finish = expect(link, pairing, key, hello.sessionId, 1, Kind.FINISH).decode<Finish>()
        require(finish.echo.contentEquals(own)) { "Phone failed authentication" }
        val phoneSigned = signed(Kind.FINISH, hello.sessionId, pairing.peerId, localId, request, own, kem.ciphertext, PROTOCOL_VERSION)
        require(verify(pairing, phoneSigned, finish.signature)) { "Phone failed authentication" }

        return SecureSession(link, hello.sessionId, localId, pairing, key, cipher, nextSequence = 1, lastReceived = 1, peerVersion = request.version)
    }

    private suspend fun sign(data: ByteArray) = withContext(signingDispatcher) { crypto.sign(data) }

    private suspend fun verify(pairing: Pairing, data: ByteArray, signature: ByteArray) =
        withContext(signingDispatcher) { crypto.verify(pairing.peerPublicKey, data, signature) }

    private fun signed(
        kind: Kind,
        sessionId: String,
        signer: String,
        verifier: String,
        hello: Hello,
        macChallenge: ByteArray,
        kemCiphertext: ByteArray,
        macVersion: Int,
    ): ByteArray {
        val versions = "${hello.version}.$macVersion".encodeToByteArray()
        return signedContent(kind, sessionId, signer, verifier, hello.challenge, hello.kemPublicKey, macChallenge, kemCiphertext, versions)
    }

    private fun seal(pairing: Pairing, key: ByteArray, sessionId: String, sequence: Long, kind: Kind, payload: ByteArray) =
        cipher.seal(Envelope(localId, pairing.peerId, sessionId, sequence, kind, payload), key)

    private suspend fun expect(link: Link, pairing: Pairing, key: ByteArray, sessionId: String, sequence: Long, kind: Kind): ByteArray {
        val envelope = cipher.open(link.receive() ?: error("Link closed during handshake"), key)
        require(envelope.kind == kind && envelope.sessionId == sessionId && envelope.sequence == sequence) { "Unexpected handshake envelope" }
        require(envelope.senderId == pairing.peerId && envelope.recipientId == localId) { "Handshake envelope from an unknown device" }
        return envelope.payload
    }
}
