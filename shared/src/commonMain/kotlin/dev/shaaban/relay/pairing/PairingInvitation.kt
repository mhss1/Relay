@file:OptIn(ExperimentalSerializationApi::class)

package dev.shaaban.relay.pairing

import dev.shaaban.relay.RelayConstants
import dev.shaaban.relay.protocol.CHALLENGE_BYTES
import dev.shaaban.relay.protocol.MAX_IDENTITY_KEY_BYTES
import dev.shaaban.relay.protocol.MAX_NAME_LENGTH
import dev.shaaban.relay.protocol.fromBase64Url
import dev.shaaban.relay.protocol.decode
import dev.shaaban.relay.protocol.isValidId
import dev.shaaban.relay.protocol.Protobuf
import dev.shaaban.relay.protocol.toBase64Url
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import kotlinx.serialization.serializer

internal const val INVITATION_TTL_MILLIS = RelayConstants.INVITATION_LIFETIME_SECONDS * 1_000L
private const val PREFIX = "relay://pair/"

@Serializable
internal class PairingInvitation(
    @ProtoNumber(1) val deviceId: String,
    @ProtoNumber(2) val name: String,
    @ProtoNumber(3) val inviteId: String,
    @ProtoNumber(4) val secret: ByteArray,
    @ProtoNumber(5) val expiresAt: Long,
    @ProtoNumber(6) val endpoint: String,
    @ProtoNumber(7) val identityPublicKey: ByteArray,
) {
    fun isExpired(now: Long) = now > expiresAt

    fun encode(): String = PREFIX + Protobuf.encodeToByteArray(serializer(), this).toBase64Url()

    companion object {
        fun create(deviceId: String, name: String, inviteId: String, secret: ByteArray, now: Long, endpoint: String, identityPublicKey: ByteArray) =
            PairingInvitation(deviceId, name.take(MAX_NAME_LENGTH), inviteId, secret, now + INVITATION_TTL_MILLIS, endpoint, identityPublicKey)

        fun decode(text: String, now: Long): PairingInvitation {
            val value = text.trim()
            require(value.startsWith(PREFIX) && value.length <= 4_096) { "This is not a Relay invitation" }
            val invitation = runCatching { value.removePrefix(PREFIX).fromBase64Url().decode<PairingInvitation>() }
                .getOrElse { throw IllegalArgumentException("This invitation is damaged") }
            with(invitation) {
                require(isValidId(deviceId) && isValidId(inviteId)) { "Invalid invitation" }
                require(secret.size == CHALLENGE_BYTES && name.length in 1..MAX_NAME_LENGTH && endpoint.length <= 512) { "Invalid invitation" }
                require(identityPublicKey.size in 1..MAX_IDENTITY_KEY_BYTES) { "Invalid invitation" }
                require(!isExpired(now) && expiresAt <= now + 5 * INVITATION_TTL_MILLIS) { "This invitation has expired. Create a new one on your Mac." }
            }
            return invitation
        }
    }
}
