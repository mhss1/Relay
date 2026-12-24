package dev.shaaban.relay

import dev.shaaban.relay.protocol.handshakeKey
import dev.shaaban.relay.protocol.hkdf
import dev.shaaban.relay.protocol.invitationKey
import dev.shaaban.relay.protocol.sessionKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class KeyDerivationTest {
    private val crypto = JcaCrypto()

    @Test
    fun hkdfMatchesRfc5869TestCase1() {
        val key = crypto.hkdf(
            secret = ByteArray(22) { 0x0b },
            info = ByteArray(10) { (0xf0 + it).toByte() },
            salt = ByteArray(13) { it.toByte() },
        )
        // The first 32 bytes of the RFC's 42-byte output.
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf", key.toHex())
    }

    @Test
    fun eachPurposeGetsItsOwnKey() {
        val secret = ByteArray(32) { 7 }
        val keys = listOf(
            secret,
            crypto.handshakeKey(secret),
            crypto.invitationKey(secret),
            crypto.sessionKey(secret, secret, "session-a"),
            crypto.sessionKey(secret, secret, "session-b"),
        ).map { it.toHex() }
        assertEquals(keys.size, keys.distinct().size)
        assertNotEquals(crypto.handshakeKey(secret).toHex(), crypto.handshakeKey(ByteArray(32) { 8 }).toHex())
    }

    private fun ByteArray.toHex() = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
}
