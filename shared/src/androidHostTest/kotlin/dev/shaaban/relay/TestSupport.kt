package dev.shaaban.relay

import dev.shaaban.relay.link.Link
import dev.shaaban.relay.link.LinkKind
import dev.shaaban.relay.pairing.PairingInvitation
import dev.shaaban.relay.pairing.Pairing
import dev.shaaban.relay.pairing.PeerStore
import dev.shaaban.relay.protocol.Envelope
import dev.shaaban.relay.protocol.EnvelopeCipher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.time.Duration
import org.bouncycastle.crypto.generators.MLKEMKeyPairGenerator
import org.bouncycastle.crypto.kems.MLKEMExtractor
import org.bouncycastle.crypto.kems.MLKEMGenerator
import org.bouncycastle.crypto.params.MLKEMKeyGenerationParameters
import org.bouncycastle.crypto.params.MLKEMParameters
import org.bouncycastle.crypto.params.MLKEMPrivateKeyParameters
import org.bouncycastle.crypto.params.MLKEMPublicKeyParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal const val BASE_TIME = 1_800_000_000_000L

/** One instance is one device: it owns an identity key. [derivedKeys] may be shared so tests can read both devices' envelopes. */
internal class JcaCrypto(val derivedKeys: MutableList<ByteArray> = mutableListOf()) : RelayCrypto {
    private val random = SecureRandom()
    private val kem = MLKEMParameters.ml_kem_768
    private val identity = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    override fun identityPublicKey(): ByteArray = identity.public.encoded

    override fun sign(data: ByteArray): ByteArray = Signature.getInstance("SHA256withECDSA").run {
        initSign(identity.private)
        update(data)
        sign()
    }

    override fun verify(publicKey: ByteArray, data: ByteArray, signature: ByteArray): Boolean = runCatching {
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(publicKey)))
            update(data)
            verify(signature)
        }
    }.getOrDefault(false)

    override fun randomBytes(count: Int) = ByteArray(count).also(random::nextBytes)
    override fun seal(key: ByteArray, nonce: ByteArray, plaintext: ByteArray) = cipher(Cipher.ENCRYPT_MODE, key, nonce).doFinal(plaintext)
    override fun open(key: ByteArray, nonce: ByteArray, ciphertext: ByteArray) = cipher(Cipher.DECRYPT_MODE, key, nonce).doFinal(ciphertext)

    override fun kemKeyPair(): KemKeyPair {
        val pair = MLKEMKeyPairGenerator().apply { init(MLKEMKeyGenerationParameters(random, kem)) }.generateKeyPair()
        return KemKeyPair((pair.public as MLKEMPublicKeyParameters).encoded, (pair.private as MLKEMPrivateKeyParameters).seed)
    }

    override fun kemEncapsulate(publicKey: ByteArray): KemEncapsulation {
        val result = MLKEMGenerator(random).generateEncapsulated(MLKEMPublicKeyParameters(kem, publicKey))
        return KemEncapsulation(result.encapsulation, result.secret)
    }

    override fun kemDecapsulate(privateKey: ByteArray, ciphertext: ByteArray): ByteArray =
        MLKEMExtractor(MLKEMPrivateKeyParameters(kem, privateKey)).extractSecret(ciphertext)

    override fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data).also { derivedKeys += it }

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
    }
}

internal class MemoryStorage : RelayStorage {
    private val values = mutableMapOf<String, String>()
    override fun read(key: String) = values[key]
    override fun write(key: String, value: String?) {
        if (value == null) values.remove(key) else values[key] = value
    }
}

internal class Recorder : RelayListener {
    val statuses = mutableListOf<RelayStatus>()
    val clipboards = mutableListOf<String>()
    val urls = mutableListOf<String>()
    val candidates = mutableListOf<RelayCandidate>()
    val otps = mutableListOf<String>()
    val deliveries = mutableListOf<Pair<String, OtpDelivery>>()
    var acceptOtp = true
    override fun onOtpClipboard(code: String): Boolean { otps += code; return acceptOtp }
    override fun onOtpDelivery(id: String, delivery: OtpDelivery) { deliveries += id to delivery }
    override fun onStatus(status: RelayStatus) { statuses += status }
    override fun onClipboard(text: String) { clipboards += text }
    val titles = mutableListOf<String>()
    override fun onOpenUrl(url: String, title: String) {
        urls += url
        titles += title
    }
    override fun onCandidate(candidate: RelayCandidate) { candidates += candidate }
}

internal class MemoryLog : RelayLog {
    val lines = mutableListOf<String>()
    override fun write(message: String) { lines += message }
}

internal class MemoryLink(override val kind: LinkKind) : Link {
    override val sendTimeout = if (kind == LinkKind.LAN) SEND_TIMEOUT else Duration.INFINITE
    lateinit var peer: MemoryLink
    private val inbox = Channel<ByteArray>(Channel.UNLIMITED)
    val sent = mutableListOf<ByteArray>()
    var deliver: (ByteArray) -> Boolean = { true }
    var beforeSend: suspend (ByteArray) -> Unit = {}
    var closed = false
        private set

    override suspend fun receive(): ByteArray? = inbox.receiveCatching().getOrNull()

    override suspend fun send(envelope: ByteArray) {
        check(!closed) { "Link closed" }
        beforeSend(envelope)
        sent += envelope
        if (deliver(envelope)) peer.inbox.trySend(envelope)
    }

    fun inject(envelope: ByteArray) {
        inbox.trySend(envelope)
    }

    override fun close() {
        if (closed) return
        closed = true
        inbox.close()
        peer.close()
    }
}

/** A Mac and a phone core wired through in-memory links on the test scheduler. */
internal class Harness(private val test: TestScope) {
    val crypto = JcaCrypto()
    val phoneCrypto = JcaCrypto(crypto.derivedKeys)
    var invitationSecret: ByteArray? = null
        private set
    private val macStorage = MemoryStorage()
    private val phoneStorage = MemoryStorage()
    val macEvents = Recorder()
    val phoneEvents = Recorder()
    val macLog = MemoryLog()
    val phoneLog = MemoryLog()
    var macNeedsBluetooth = false
        private set
    var mac = core(RelayRole.MAC)
        private set
    var phone = core(RelayRole.PHONE)
        private set

    val now: Long get() = BASE_TIME + test.testScheduler.currentTime

    fun invite(): String = mac.createInvitation("127.0.0.1:43921").also {
        invitationSecret = PairingInvitation.decode(it, now).secret
    }

    val pairingKey: ByteArray get() = checkNotNull(PeerStore(macStorage, crypto).pairing).key

    fun decrypt(bytes: ByteArray): Envelope {
        val cipher = EnvelopeCipher(crypto)
        val keys = crypto.derivedKeys + listOfNotNull(PeerStore(macStorage, crypto).pairing?.key, invitationSecret)
        for (key in keys) {
            try {
                return cipher.open(bytes, key)
            } catch (_: Exception) {
            }
        }
        error("Envelope could not be decrypted with the test session, pairing or invitation keys")
    }

    /** Pairs and, like a user who compared the codes, confirms on the Mac. */
    fun pair(): Pair<MemoryLink, MemoryLink> {
        phone.acceptInvitation(invite())
        val links = connect()
        mac.confirmPairing(true)
        test.runCurrent()
        return links
    }

    /** The Mac's stored view of the pairing: the phone's id and identity key, and the shared pairing key. */
    val macPairing: Pairing get() = checkNotNull(PeerStore(macStorage, crypto).pairing)
    val macId: String get() = PeerStore(macStorage, crypto).deviceId

    /** Two connected ends that no core is serving yet. */
    fun link(kind: LinkKind = LinkKind.LAN): Pair<MemoryLink, MemoryLink> {
        val macSide = MemoryLink(kind)
        val phoneSide = MemoryLink(kind)
        macSide.peer = phoneSide
        phoneSide.peer = macSide
        return macSide to phoneSide
    }

    fun connect(kind: LinkKind = LinkKind.LAN, macDelivers: (ByteArray) -> Boolean = { true }): Pair<MemoryLink, MemoryLink> {
        val (macSide, phoneSide) = link(kind)
        macSide.deliver = macDelivers
        test.backgroundScope.launch { mac.run(macSide) }
        test.backgroundScope.launch { phone.run(phoneSide) }
        test.runCurrent()
        return macSide to phoneSide
    }

    fun restart() {
        mac = core(RelayRole.MAC)
        phone = core(RelayRole.PHONE)
    }

    private fun core(role: RelayRole): RelayCore {
        val isMac = role == RelayRole.MAC
        return RelayCore(
            role = role,
            deviceName = if (isMac) "Test Mac" else "Test Phone",
            crypto = if (isMac) crypto else phoneCrypto,
            store = PeerStore(if (isMac) macStorage else phoneStorage, crypto),
            listener = if (isMac) macEvents else phoneEvents,
            scope = test.backgroundScope,
            clock = { now },
            onBluetoothNeeded = { if (isMac) macNeedsBluetooth = it },
            log = if (isMac) macLog else phoneLog,
            // A separate dispatcher on the test clock, so tests also cover the hop off the core's thread.
            signingDispatcher = StandardTestDispatcher(test.testScheduler),
        ).also { it.start() }
    }
}
