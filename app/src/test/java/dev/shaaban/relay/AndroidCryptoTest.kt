package dev.shaaban.relay

import dev.shaaban.relay.platform.AndroidCrypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Base64
import javax.crypto.AEADBadTagException

class AndroidCryptoTest {
    private val crypto = AndroidCrypto()
    @Test fun aes256GcmKnownAnswerUsesCiphertextThenTag() {
        val sealed = crypto.seal(ByteArray(32), ByteArray(12), ByteArray(16))
        assertEquals("cea7403d4d606b6e074ec5d3baf39d18d0d1c8a799996bf0265b98b5d48ab919", sealed.joinToString("") { "%02x".format(it) })
        assertArrayEquals(ByteArray(16), crypto.open(ByteArray(32), ByteArray(12), sealed))
    }
    @Test fun rejectsChangedNonceCiphertextAndTag() {
        val key = crypto.randomBytes(32)
        val nonce = crypto.randomBytes(12)
        val encrypted = crypto.seal(key, nonce, "private text".toByteArray())
        val changedNonce = nonce.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertThrows(AEADBadTagException::class.java) { crypto.open(key, changedNonce, encrypted) }
        for (index in listOf(0, encrypted.lastIndex)) {
            val changed = encrypted.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }
            assertThrows(AEADBadTagException::class.java) { crypto.open(key, nonce, changed) }
        }
    }
    @Test fun mlKemRoundTripUsesStandardSizes() {
        val pair = crypto.kemKeyPair()
        val sent = crypto.kemEncapsulate(pair.publicKey)
        assertEquals(1184, pair.publicKey.size)
        assertEquals(1088, sent.ciphertext.size)
        assertEquals(32, sent.secret.size)
        assertArrayEquals(sent.secret, crypto.kemDecapsulate(pair.privateKey, sent.ciphertext))
    }
    @Test fun mlKemDecapsulatesCryptoKitCiphertext() {
        val secret = crypto.kemDecapsulate(ByteArray(64) { it.toByte() }, Base64.getDecoder().decode(CRYPTOKIT_CIPHERTEXT))
        assertEquals("c4a323acccbbbbb96452c2221de79054947f74b04159fe49644495b3b0b20bf9", secret.hex())
    }
    @Test fun hmacSha256KnownAnswer() {
        val mac = crypto.hmacSha256("Jefe".toByteArray(), "what do ya want for nothing?".toByteArray())
        assertEquals("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843", mac.hex())
    }
    @Test fun verifiesCryptoKitSignatureAndRejectsChanges() {
        val key = Base64.getDecoder().decode("MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAExmuXj+U+Ug4ciqM/DhGQaV0XIZ/iy6VgN2hNUOkJjQtZRfGbP2iuwqkY1n1tuWa5KwhiHLXoXQcX+p8YXwVJEA==")
        val signature = Base64.getDecoder().decode("MEQCIC69LgotsPGW56zKMDlnp7/Gt4CdqRSq93yG/f7JGAd3AiBlnCJWO3zek5/zFGASAZjOl0a3Ayv20EEpG1NJ02hkVg==")
        val message = "Relay signature test".toByteArray()
        assertEquals(true, crypto.verify(key, message, signature))
        assertEquals(false, crypto.verify(key, "Relay signature tesT".toByteArray(), signature))
        assertEquals(false, crypto.verify(key, message, signature.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }))
        assertEquals(false, crypto.verify(ByteArray(91), message, signature))
    }
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
}

/** Encapsulated by CryptoKit on macOS for the ML-KEM-768 key whose seed is the bytes 0..63. */
private const val CRYPTOKIT_CIPHERTEXT = "2ulEwjv02FwiDhL9FAv0sdDSH2tMPEHksnB/+HR7/06bS145z+d0CmEC5mZTqt/77sQbPGFLuhUk0ODMRs4bvRN3dZSzOMVThI7F6qWZjpneeKQCG5c8ylROtptQxPH3HqMqzeuzuMn0Y6UnsMbRo2G5K0AWavWHeREx4D3lgHiyxVL039KbKxLNxrj8PCMPznBM7DRs/rWaFv0MlNs/SGdXKAvAazT8PqAP1mGQGLkA+MBmkxy2VAXFGpnvNNYB/x2Oir/P5kIKQA5DEg25J0zUfyEtxNjVyqA4PQvywPyeL48IzPj8Mx6xe9ADj8wXB8eHQ0t+2VUCLPnZ9LUCApTb90T9CgfT23QZbgk34jH2PG0bc7KHb7teUXFMB/7xjyjHmjgmq1n0adegMgQbYCFZzlUw7ss0TkC0SSUJRwQhuCnkHZY9R2uRwg9Q6neLrArvWtzDH8rLZhhTnl5ZpmAZuE5uNqaXCTmeMVep5u09LeVTWcBywmJnjy+fBaP9Rc61oJhnFiBPrCT++BMttCcZQzunZwhJUuVUEj1R6lmKnN5e+W/XkReDZ3U/kHMSFqv8FMcrvRye+DAfnpD5pmhZyq18RzXLLa8gYCTzTZXU7bTFpU2qiDRrMikOxpxEPm2u/eg631zFqk8eyil0CSPYIIVuPw5RS8ASF1FKYmxosO4Jf8dp1ow5G8t8X9f3BysTQDwK5NV6GRWJ8lHSQVWY8dmosl1xechw264VJwjwWJGKFMlSFBT1er6aQqwqwMQ+gVFezKvhk9U8MiJRt3gHrasVeHYHj05b/PVIdPHf1cFUlunWkS1d1AXMWkCJ6nHWGZr+4z+qfirLryf3cTyimxWt+Ql9a4IcZkdJqARl4ztJ11FiUv/XfynwJzGZ2AsRmbkVdLn2xlr1lELbtR1YX3NrkV2hbziHfk/sU6J7FTh7IWIAglo7X8uIFnxpskeCzASLMvuEjJjFK6lqao7C/2MBTQ9pweuGlk0s6jGXMmVd2Tv3uiTBtX0nR9fe10mgfRyV2hMY8cvF+P2iOUdlIk/fp3heHdmJzwLLNAvyLZTcNq17moOhVOHOyULhGSxKTpntThNj+hJUZCYQoyLU6waI5UOJWTzXV2iFs7wyjDCgEPrkRk8RX3JBcXgT1OidlqZVRdsuBMaa/KZP03y1VqoQJ+CKjF/ouS+gjKlgUTHCRo+OmPEiqL1/ilU5pejyGYlUzdEAnkekzvUOpOxe9V1EB/WTqmOpqz6rawlvyYUwRso7iMTTcaaOuwIXBZ+RSOsgm8C1KySFtXZGA11X49IcbiffzI2E2x9b0H2eCT8Hzh0Zter7JoOjxEPAqjVdzaGJJMApV1ZXdXnxvscvue/mXVTAEpUiW3QcYsV8nTxr4DgMVnHM8z+iVvK+oUjVNkcEfjnFc/aBUp3FEiu4YPntRUzRMx4H9auZEoc="
