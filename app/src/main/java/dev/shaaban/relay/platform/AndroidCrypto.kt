package dev.shaaban.relay.platform

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dev.shaaban.relay.KemEncapsulation
import dev.shaaban.relay.KemKeyPair
import dev.shaaban.relay.RelayCrypto
import org.bouncycastle.crypto.generators.MLKEMKeyPairGenerator
import org.bouncycastle.crypto.kems.MLKEMExtractor
import org.bouncycastle.crypto.kems.MLKEMGenerator
import org.bouncycastle.crypto.params.MLKEMKeyGenerationParameters
import org.bouncycastle.crypto.params.MLKEMParameters
import org.bouncycastle.crypto.params.MLKEMPrivateKeyParameters
import org.bouncycastle.crypto.params.MLKEMPublicKeyParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val IDENTITY_ALIAS = "relay.identity.v1"
private const val SIGNATURE_ALGORITHM = "SHA256withECDSA"

/**
 * Android has no platform ML-KEM, so the key exchange uses Bouncy Castle. ML-KEM private keys are the 64-byte seed.
 * The identity key is a P-256 key in the Android Keystore: it can sign, but it cannot be read out of the device.
 */
class AndroidCrypto : RelayCrypto {
    private val random = SecureRandom()
    private val kem = MLKEMParameters.ml_kem_768
    private val identity: Identity by lazy(::loadOrCreateIdentity)

    override fun randomBytes(count: Int): ByteArray = ByteArray(count).also(random::nextBytes)

    override fun seal(key: ByteArray, nonce: ByteArray, plaintext: ByteArray): ByteArray =
        cipher(Cipher.ENCRYPT_MODE, key, nonce).doFinal(plaintext)

    override fun open(key: ByteArray, nonce: ByteArray, ciphertext: ByteArray): ByteArray =
        cipher(Cipher.DECRYPT_MODE, key, nonce).doFinal(ciphertext)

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
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

    override fun identityPublicKey(): ByteArray = identity.publicKey

    override fun sign(data: ByteArray): ByteArray = Signature.getInstance(SIGNATURE_ALGORITHM).run {
        initSign(identity.privateKey)
        update(data)
        sign()
    }

    override fun verify(publicKey: ByteArray, data: ByteArray, signature: ByteArray): Boolean = runCatching {
        Signature.getInstance(SIGNATURE_ALGORITHM).run {
            initVerify(KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(publicKey)))
            update(data)
            verify(signature)
        }
    }.getOrDefault(false)

    private fun loadOrCreateIdentity(): Identity {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!keyStore.containsAlias(IDENTITY_ALIAS)) {
            val spec = KeyGenParameterSpec.Builder(IDENTITY_ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
        }
        return Identity(keyStore.getKey(IDENTITY_ALIAS, null) as PrivateKey, keyStore.getCertificate(IDENTITY_ALIAS).publicKey.encoded)
    }

    private class Identity(val privateKey: PrivateKey, val publicKey: ByteArray)

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        }
}
