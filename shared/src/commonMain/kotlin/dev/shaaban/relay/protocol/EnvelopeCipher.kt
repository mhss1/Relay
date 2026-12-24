package dev.shaaban.relay.protocol

import dev.shaaban.relay.RelayCrypto

private const val NONCE_BYTES = 12
private const val TAG_BYTES = 16
private const val MAX_PLAINTEXT_BYTES = MAX_ENVELOPE_BYTES - NONCE_BYTES - TAG_BYTES

internal class EnvelopeCipher(private val crypto: RelayCrypto) {

    fun seal(envelope: Envelope, key: ByteArray): ByteArray = sealBytes(envelope.encode(), key)

    fun open(bytes: ByteArray, key: ByteArray): Envelope = openBytes(bytes, key).decode()

    fun sealBytes(plaintext: ByteArray, key: ByteArray): ByteArray {
        check(plaintext.size <= MAX_PLAINTEXT_BYTES) { "Envelope exceeds $MAX_ENVELOPE_BYTES bytes" }
        val nonce = crypto.randomBytes(NONCE_BYTES)
        return nonce + crypto.seal(key, nonce, plaintext)
    }

    fun openBytes(bytes: ByteArray, key: ByteArray): ByteArray {
        require(bytes.size in (NONCE_BYTES + TAG_BYTES)..MAX_ENVELOPE_BYTES) { "Invalid envelope size" }
        val nonce = bytes.copyOfRange(0, NONCE_BYTES)
        val ciphertext = bytes.copyOfRange(NONCE_BYTES, bytes.size)
        return crypto.open(key, nonce, ciphertext)
    }
}
