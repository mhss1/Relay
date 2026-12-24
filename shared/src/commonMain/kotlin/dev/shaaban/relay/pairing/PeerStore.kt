@file:OptIn(ExperimentalSerializationApi::class)

package dev.shaaban.relay.pairing

import dev.shaaban.relay.RelayCrypto
import dev.shaaban.relay.RelayStorage
import dev.shaaban.relay.protocol.OpenUrl
import dev.shaaban.relay.protocol.KEY_BYTES
import dev.shaaban.relay.protocol.fromBase64Url
import dev.shaaban.relay.protocol.decode
import dev.shaaban.relay.protocol.isValidId
import dev.shaaban.relay.protocol.randomId
import dev.shaaban.relay.protocol.toBase64Url
import dev.shaaban.relay.protocol.encode
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

private const val IDENTITY_KEY = "relay.identity"
private const val PAIRING_KEY = "relay.peer"
private const val ENDPOINT_KEY = "relay.endpoint"

@Serializable
internal class Pairing(
    @ProtoNumber(1) val peerId: String,
    @ProtoNumber(2) val peerName: String,
    @ProtoNumber(3) val key: ByteArray,
    @ProtoNumber(4) val pendingUrls: List<OpenUrl> = emptyList(),
    @ProtoNumber(5) val openedUrls: List<OpenedUrl> = emptyList(),
    @ProtoNumber(6) val peerPublicKey: ByteArray,
) {
    fun with(pendingUrls: List<OpenUrl> = this.pendingUrls, openedUrls: List<OpenedUrl> = this.openedUrls) =
        Pairing(peerId, peerName, key, pendingUrls, openedUrls, peerPublicKey)
}

@Serializable
internal data class OpenedUrl(
    @ProtoNumber(1) val id: String,
    @ProtoNumber(2) val expiresAt: Long,
)

internal class PeerStore(private val storage: RelayStorage, crypto: RelayCrypto) {

    val deviceId: String = read(IDENTITY_KEY) ?: crypto.randomId().also { storage.write(IDENTITY_KEY, it) }

    var pairing: Pairing? = loadPairing()
        set(value) {
            storage.write(PAIRING_KEY, value?.encode()?.toBase64Url())
            field = value
        }

    var endpoint: String? = read(ENDPOINT_KEY)
        set(value) {
            if (value == field) return
            storage.write(ENDPOINT_KEY, value)
            field = value
        }

    private fun read(key: String): String? = runCatching { storage.read(key) }.getOrNull()

    private fun loadPairing(): Pairing? {
        val encoded = read(PAIRING_KEY) ?: return null
        val pairing = runCatching { encoded.fromBase64Url().decode<Pairing>() }.getOrNull()
        return pairing?.takeIf { isValidId(it.peerId) && it.key.size == KEY_BYTES && it.peerPublicKey.isNotEmpty() }
    }
}
