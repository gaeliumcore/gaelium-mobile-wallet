package io.gaelium.wallet.storage

import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure unit tests for WalletCrypto. No network, no filesystem, no Android.
 *
 * PBKDF2 is intentionally slow (~half a second at 600k iterations).
 * The full test class runs in a few seconds.
 */
class WalletCryptoTest {

    private val params = GaeliumMainNetParams.instance

    private fun sampleWifs(count: Int): List<String> =
        (1..count).map {
            GaeliumKeyGenerator.generate(params).privateKeyWif
        }

    @Test
    fun `encrypt then decrypt roundtrips a single key`() {
        val wifs = sampleWifs(1)
        val password = "correct horse battery staple".toCharArray()

        val encrypted = WalletCrypto.encrypt(wifs, password)
        val decrypted = WalletCrypto.decrypt(encrypted, password)

        assertEquals(wifs, decrypted)
    }

    @Test
    fun `encrypt then decrypt roundtrips multiple keys`() {
        val wifs = sampleWifs(5)
        val password = "TrustNoOne_2026!".toCharArray()

        val encrypted = WalletCrypto.encrypt(wifs, password)
        val decrypted = WalletCrypto.decrypt(encrypted, password)

        assertEquals(5, decrypted.size)
        assertEquals(wifs, decrypted)
    }

    @Test
    fun `two encryptions of the same content produce different ciphertexts`() {
        val wifs = sampleWifs(1)
        val password = "same password twice".toCharArray()

        val e1 = WalletCrypto.encrypt(wifs, password)
        val e2 = WalletCrypto.encrypt(wifs, password)

        assertNotEquals("Salts must differ", e1.salt, e2.salt)
        assertNotEquals("IVs must differ", e1.iv, e2.iv)
        assertNotEquals("Ciphertexts must differ", e1.ciphertext, e2.ciphertext)
    }

    @Test
    fun `wrong password throws WrongPassword`() {
        val wifs = sampleWifs(1)
        val encrypted = WalletCrypto.encrypt(wifs, "goodpass".toCharArray())

        assertThrows(WalletCryptoException.WrongPassword::class.java) {
            WalletCrypto.decrypt(encrypted, "badpass".toCharArray())
        }
    }

    @Test
    fun `tampered ciphertext throws WrongPassword`() {
        val wifs = sampleWifs(1)
        val password = "goodpass".toCharArray()
        val encrypted = WalletCrypto.encrypt(wifs, password)

        // Flip one character in the base64 ciphertext.
        val chars = encrypted.ciphertext.toCharArray()
        chars[0] = if (chars[0] == 'A') 'B' else 'A'
        val tampered = encrypted.copy(ciphertext = String(chars))

        assertThrows(WalletCryptoException::class.java) {
            WalletCrypto.decrypt(tampered, password)
        }
    }

    @Test
    fun `json serialization roundtrip preserves the file`() {
        val wifs = sampleWifs(2)
        val password = "some password".toCharArray()
        val encrypted = WalletCrypto.encrypt(wifs, password)

        val jsonString = WalletCrypto.toJson(encrypted)
        val restored = WalletCrypto.fromJson(jsonString)

        assertEquals(encrypted, restored)

        // And the restored file must still decrypt correctly.
        val decrypted = WalletCrypto.decrypt(restored, password)
        assertEquals(wifs, decrypted)
    }

    @Test
    fun `unsupported version throws UnsupportedFormat`() {
        val wifs = sampleWifs(1)
        val encrypted = WalletCrypto.encrypt(wifs, "pw".toCharArray())
        val futureVersion = encrypted.copy(version = 999)

        assertThrows(WalletCryptoException.UnsupportedFormat::class.java) {
            WalletCrypto.decrypt(futureVersion, "pw".toCharArray())
        }
    }

    @Test
    fun `sample json output has expected structure`() {
        val wifs = sampleWifs(1)
        val encrypted = WalletCrypto.encrypt(wifs, "pw".toCharArray())
        val jsonString = WalletCrypto.toJson(encrypted)

        println("[unit] sample wallet file (WITH real WIF) truncated:")
        println("[unit] ${jsonString.take(200)}...")

        assertTrue("JSON should contain version", jsonString.contains("\"version\":1"))
        assertTrue("JSON should declare AES-256-GCM", jsonString.contains("AES-256-GCM"))
        assertTrue("JSON should declare PBKDF2", jsonString.contains("PBKDF2WithHmacSHA256"))
        assertTrue("JSON should contain a salt field", jsonString.contains("\"salt\""))
        assertTrue("JSON should contain an iv field", jsonString.contains("\"iv\""))
        assertTrue("JSON should contain a ciphertext field", jsonString.contains("\"ciphertext\""))
    }
}
