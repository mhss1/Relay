package dev.shaaban.relay.platform

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.shaaban.relay.RelayStorage
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import androidx.core.content.edit

private const val KEY_ALIAS = "relay.storage.v1"
private const val IV_BYTES = 12

/** Values are AES-GCM encrypted with a non-exportable Android Keystore key, bound to their storage key. */
class ProtectedStorage(context: Context) : RelayStorage {
    private val preferences = context.getSharedPreferences("relay_protected", Context.MODE_PRIVATE)
    private val secretKey: SecretKey by lazy { loadOrCreateKey() }

    override fun read(key: String): String? {
        val encoded = preferences.getString(key, null) ?: return null
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        require(bytes.size > IV_BYTES) { "Invalid protected record" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, bytes, 0, IV_BYTES))
            updateAAD(key.encodeToByteArray())
        }
        return cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
    }

    override fun write(key: String, value: String?) {
        preferences.edit(commit = true) {
            if (value == null) {
                remove(key)
            } else {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                    init(Cipher.ENCRYPT_MODE, secretKey)
                    updateAAD(key.encodeToByteArray())
                }
                val sealed = cipher.iv + cipher.doFinal(value.encodeToByteArray())
                putString(key, Base64.encodeToString(sealed, Base64.NO_WRAP))
            }
        }
    }

    private fun loadOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
    }
}
