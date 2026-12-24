@file:OptIn(ExperimentalSerializationApi::class)

package dev.shaaban.relay.protocol

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import kotlinx.serialization.serializer

internal const val PROTOCOL_VERSION = 1

internal val Protobuf = ProtoBuf { encodeDefaults = false }

internal inline fun <reified T> T.encode(): ByteArray = Protobuf.encodeToByteArray(serializer<T>(), this)

internal inline fun <reified T> ByteArray.decode(): T = Protobuf.decodeFromByteArray(serializer<T>(), this)

@Serializable(with = KindSerializer::class)
internal enum class Kind(val number: Int) {
    UNKNOWN(0),
    PAIR_REQUEST(1),
    PAIR_RESPONSE(2),
    HELLO(3),
    PROOF(4),
    FINISH(5),
    CLIPBOARD(6),
    OPEN_URL(7),
    OPEN_URL_ACK(8),
    PING(9),
    PONG(10),
    OTP(11),
    OTP_ACK(12),
}

internal object KindSerializer : KSerializer<Kind> {
    override val descriptor = PrimitiveSerialDescriptor("dev.shaaban.relay.protocol.Kind", PrimitiveKind.INT)

    override fun serialize(encoder: Encoder, value: Kind) = encoder.encodeInt(value.number)

    override fun deserialize(decoder: Decoder): Kind {
        val number = decoder.decodeInt()
        return Kind.entries.firstOrNull { it.number == number } ?: Kind.UNKNOWN
    }
}

@Serializable
internal class Envelope(
    @ProtoNumber(1) val senderId: String,
    @ProtoNumber(2) val recipientId: String,
    @ProtoNumber(3) val sessionId: String,
    @ProtoNumber(4) val sequence: Long,
    @ProtoNumber(5) val kind: Kind,
    @ProtoNumber(6) val payload: ByteArray,
)

@Serializable
internal class PairRequest(
    @ProtoNumber(1) val challenge: ByteArray,
    @ProtoNumber(2) val name: String,
    @ProtoNumber(3) val kemPublicKey: ByteArray,
    @ProtoNumber(4) val identityKey: ByteArray,
    @ProtoNumber(5) val signature: ByteArray,
)

/** [sealedKey] is the pairing key encrypted with a key that only the owner of the request's ML-KEM key can derive. */
@Serializable
internal class PairResponse(
    @ProtoNumber(1) val sealedKey: ByteArray,
    @ProtoNumber(2) val name: String,
    @ProtoNumber(3) val echo: ByteArray,
    @ProtoNumber(4) val kemCiphertext: ByteArray,
    @ProtoNumber(5) val signature: ByteArray,
)

@Serializable
internal class Hello(
    @ProtoNumber(1) val challenge: ByteArray,
    @ProtoNumber(2) val kemPublicKey: ByteArray,
    @ProtoNumber(3) val version: Int,
)

@Serializable
internal class Proof(
    @ProtoNumber(1) val challenge: ByteArray,
    @ProtoNumber(2) val echo: ByteArray,
    @ProtoNumber(3) val kemCiphertext: ByteArray,
    @ProtoNumber(4) val signature: ByteArray,
    @ProtoNumber(5) val version: Int,
)

@Serializable
internal class Finish(
    @ProtoNumber(1) val echo: ByteArray,
    @ProtoNumber(2) val signature: ByteArray,
)

/** The exact bytes a device signs. [kind] keeps a signature made for one message from being accepted as another. */
@Serializable
internal class SignedContent(
    @ProtoNumber(1) val kind: Kind,
    @ProtoNumber(2) val session: String,
    @ProtoNumber(3) val signer: String,
    @ProtoNumber(4) val verifier: String,
    @ProtoNumber(5) val values: List<ByteArray>,
)

internal fun signedContent(kind: Kind, session: String, signer: String, verifier: String, vararg values: ByteArray): ByteArray =
    SignedContent(kind, session, signer, verifier, values.toList()).encode()

@Serializable
internal data class ClipboardText(
    @ProtoNumber(1) val id: String,
    @ProtoNumber(3) val expiresAt: Long,
    @ProtoNumber(4) val text: String = "",
    @ProtoNumber(9) val observedAt: Long = 0,
)

@Serializable
internal data class OpenUrl(
    @ProtoNumber(1) val id: String,
    @ProtoNumber(3) val url: String,
    @ProtoNumber(6) val expiresAt: Long,
    @ProtoNumber(7) val title: String = "",
)

@Serializable
internal class OpenUrlAck(@ProtoNumber(1) val id: String)

@Serializable
internal data class OtpClipboard(
    @ProtoNumber(1) val id: String,
    @ProtoNumber(2) val code: String,
    @ProtoNumber(3) val expiresAt: Long,
)

@Serializable
internal class OtpAck(
    @ProtoNumber(1) val id: String,
    @ProtoNumber(2) val copied: Boolean,
)
