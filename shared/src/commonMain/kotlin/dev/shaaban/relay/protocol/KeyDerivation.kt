package dev.shaaban.relay.protocol

import dev.shaaban.relay.RelayCrypto

/** HKDF-SHA256 (RFC 5869) for one 32-byte key: Extract, then the first block of Expand. */
internal fun RelayCrypto.hkdf(secret: ByteArray, info: ByteArray, salt: ByteArray = ByteArray(32)): ByteArray {
    val prk = hmacSha256(salt, secret)
    return hmacSha256(prk, info + byteArrayOf(1))
}

private fun RelayCrypto.derive(secret: ByteArray, label: String, salt: ByteArray = ByteArray(32)) =
    hkdf(secret, "relay v1 $label".encodeToByteArray(), salt)

/** Seals HELLO and PROOF. */
internal fun RelayCrypto.handshakeKey(pairingKey: ByteArray) = derive(pairingKey, "handshake")

/** Seals FINISH and everything after it: the pairing key and this session's ML-KEM secret, bound to the session id. */
internal fun RelayCrypto.sessionKey(pairingKey: ByteArray, kemSecret: ByteArray, sessionId: String) =
    derive(kemSecret, "session $sessionId", salt = pairingKey)

/** Keys the 6-digit pairing confirmation code. */
internal fun RelayCrypto.confirmationKey(pairingKey: ByteArray) = derive(pairingKey, "confirmation")

/** Seals PAIR_REQUEST and PAIR_RESPONSE. */
internal fun RelayCrypto.invitationKey(invitationSecret: ByteArray) = derive(invitationSecret, "invitation")

/** Seals the pairing key inside PAIR_RESPONSE: the invitation secret and the pairing's ML-KEM secret. */
internal fun RelayCrypto.exchangeKey(invitationSecret: ByteArray, kemSecret: ByteArray) =
    derive(kemSecret, "exchange", salt = invitationSecret)
