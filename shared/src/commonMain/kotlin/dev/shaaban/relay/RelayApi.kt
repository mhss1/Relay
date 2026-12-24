package dev.shaaban.relay

enum class RelayRole { MAC, PHONE }

enum class Connection { UNPAIRED, PAIRING, OFFLINE, CONNECTING, LAN, BLUETOOTH }

data class RelayStatus(
    val paired: Boolean,
    val peerName: String,
    val connection: Connection,
    val pendingLinks: Int,
    val message: String,
    /**
     * Six digits shown on both devices while a new pairing waits for the user to confirm it on the Mac; empty otherwise.
     * The Mac must call [RelayNode.confirmPairing] only after the user saw the same digits on the phone.
     */
    val pairingCode: String,
    val updateHint: String,
)

enum class OtpDelivery { WAITING, COPIED, REJECTED, EXPIRED, REPLACED, CANCELLED }

class RelayCandidate(
    val id: String,
    val url: String,
    val expiresAtMillis: Long,
)

interface RelayListener {
    fun onStatus(status: RelayStatus)
    fun onClipboard(text: String)
    fun onOpenUrl(url: String, title: String)
    fun onCandidate(candidate: RelayCandidate)
    /** Return true only after the platform clipboard was written successfully. */
    fun onOtpClipboard(code: String): Boolean = false
    fun onOtpDelivery(id: String, delivery: OtpDelivery) {}
}

/** Connection diary for investigating disconnections. Implementations add timestamps and must not block. */
interface RelayLog {
    fun write(message: String)
}

/** [publicKey] is the 1184-byte FIPS 203 encoding. [privateKey] never leaves the device that created it. */
class KemKeyPair(val publicKey: ByteArray, val privateKey: ByteArray)

/** The 1088-byte [ciphertext] carries the 32-byte [secret] to the owner of the public key. */
class KemEncapsulation(val ciphertext: ByteArray, val secret: ByteArray)

interface RelayCrypto {
    @Throws(Exception::class)
    fun randomBytes(count: Int): ByteArray

    /** Returns AES-256-GCM ciphertext followed by its 16-byte tag. */
    @Throws(Exception::class)
    fun seal(key: ByteArray, nonce: ByteArray, plaintext: ByteArray): ByteArray

    /** Throws when authentication fails. */
    @Throws(Exception::class)
    fun open(key: ByteArray, nonce: ByteArray, ciphertext: ByteArray): ByteArray

    /** A fresh ML-KEM-768 key pair. */
    @Throws(Exception::class)
    fun kemKeyPair(): KemKeyPair

    @Throws(Exception::class)
    fun kemEncapsulate(publicKey: ByteArray): KemEncapsulation

    @Throws(Exception::class)
    fun kemDecapsulate(privateKey: ByteArray, ciphertext: ByteArray): ByteArray

    @Throws(Exception::class)
    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray

    /**
     * This device's long-term P-256 public key in X.509 (SubjectPublicKeyInfo) DER. Created on first use.
     * The private key stays in hardware-backed storage (Android Keystore, Secure Enclave) and cannot be exported.
     */
    @Throws(Exception::class)
    fun identityPublicKey(): ByteArray

    /** ECDSA P-256 with SHA-256 over [data] by this device's identity key, DER-encoded. */
    @Throws(Exception::class)
    fun sign(data: ByteArray): ByteArray

    /** False for a wrong signature as well as for a malformed key or signature. */
    fun verify(publicKey: ByteArray, data: ByteArray, signature: ByteArray): Boolean
}

/** Persistent, protected (Keystore/Keychain) string storage. Writes must be durable when they return. */
interface RelayStorage {
    fun read(key: String): String?

    @Throws(Exception::class)
    fun write(key: String, value: String?)
}

/**
 * Platform Bluetooth LE adapter. The Mac acts as central, the phone as peripheral.
 * At most one chunk is in flight per link; report its completion with [BleEvents.onSent].
 */
interface BleRadio {
    fun start(events: BleEvents)
    fun setActive(active: Boolean)
    fun send(linkId: String, chunk: ByteArray)
    fun disconnect(linkId: String)
    fun stop()
}

/** Safe to call from any thread. */
interface BleEvents {
    fun onConnected(linkId: String, maxChunkSize: Int)
    fun onMaxChunkSize(linkId: String, maxChunkSize: Int)
    fun onChunk(linkId: String, chunk: ByteArray)
    fun onSent(linkId: String, success: Boolean)
    fun onDisconnected(linkId: String)
}
