package dev.shaaban.relay

import dev.shaaban.relay.link.LinkKind
import dev.shaaban.relay.pairing.Pairing
import dev.shaaban.relay.protocol.Kind
import dev.shaaban.relay.protocol.MAX_ENVELOPE_BYTES
import dev.shaaban.relay.protocol.PROTOCOL_VERSION
import dev.shaaban.relay.protocol.Envelope
import dev.shaaban.relay.protocol.EnvelopeCipher
import dev.shaaban.relay.protocol.encode
import dev.shaaban.relay.session.SecureSession
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.seconds

class EnvelopeCipherTest {
    private val crypto = JcaCrypto()
    private val cipher = EnvelopeCipher(crypto)
    private val key = crypto.randomBytes(32)

    private fun envelope(payload: ByteArray = "private clipboard text".encodeToByteArray()) =
        Envelope("phone-device-identity", "mac-device-identity", "fresh-session-identity", 2, Kind.CLIPBOARD, payload)

    @Test
    fun encryptsMetadataAndPayloadTogether() {
        val original = envelope()
        val sealed = cipher.seal(original, key)
        val visible = sealed.decodeToString()
        for (value in listOf(original.senderId, original.recipientId, original.sessionId, original.payload.decodeToString())) {
            assertFalse(visible.contains(value))
        }

        val opened = cipher.open(sealed, key)
        assertEquals(original.senderId, opened.senderId)
        assertEquals(original.recipientId, opened.recipientId)
        assertEquals(original.sessionId, opened.sessionId)
        assertEquals(original.sequence, opened.sequence)
        assertEquals(original.kind, opened.kind)
        assertContentEquals(original.payload, opened.payload)
    }

    @Test
    fun rejectsChangedNonceCiphertextTagAndWrongKey() {
        val sealed = cipher.seal(envelope(), key)
        for (index in listOf(0, 12, sealed.lastIndex)) {
            val changed = sealed.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }
            assertFails { cipher.open(changed, key) }
        }
        assertFails { cipher.open(sealed, crypto.randomBytes(32)) }
        assertFails { cipher.open(sealed.copyOf(sealed.size - 1), key) }
    }

    @Test
    fun enforcesWireSizeLimitIncludingNonceAndTag() {
        val oversized = envelope(ByteArray(MAX_ENVELOPE_BYTES))
        val protobufOverhead = oversized.encode().size - oversized.payload.size
        val payload = ByteArray(MAX_ENVELOPE_BYTES - 12 - 16 - protobufOverhead)
        val sealed = cipher.seal(envelope(payload), key)
        assertEquals(MAX_ENVELOPE_BYTES, sealed.size)
        assertContentEquals(payload, cipher.open(sealed, key).payload)
        assertFails { cipher.seal(envelope(ByteArray(payload.size + 1)), key) }
        for (size in listOf(0, 27, MAX_ENVELOPE_BYTES + 1)) {
            assertFails { cipher.open(ByteArray(size), key) }
        }
    }

    @Test
    fun authenticatedRecordsStillRequireCorrectParticipantsSessionAndSequence() = runTest {
        val original = envelope()
        val invalid = listOf(
            Envelope("another-phone", original.recipientId, original.sessionId, 2, original.kind, original.payload),
            Envelope(original.senderId, "another-mac", original.sessionId, 2, original.kind, original.payload),
            Envelope(original.senderId, original.recipientId, "older-session", 2, original.kind, original.payload),
            Envelope(original.senderId, original.recipientId, original.sessionId, 1, original.kind, original.payload),
        )
        val peer = Pairing(original.senderId, "Phone", key, peerPublicKey = ByteArray(0))
        for (envelope in invalid) {
            val link = MemoryLink(LinkKind.LAN)
            val session = SecureSession(link, original.sessionId, original.recipientId, peer, key, cipher, 1, 1, PROTOCOL_VERSION)
            link.inject(cipher.seal(envelope, key))
            assertFails { session.receive(1.seconds) }
        }
    }
}
