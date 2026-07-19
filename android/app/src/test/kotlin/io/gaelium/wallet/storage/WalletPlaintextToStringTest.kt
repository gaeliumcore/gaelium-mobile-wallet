package io.gaelium.wallet.storage

import io.gaelium.wallet.keys.GaeliumKeyGenerator
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WalletPlaintextToStringTest {

    @Test
    fun `toString does not contain any WIF from the keys list`() {
        val key1 = GaeliumKeyGenerator.generate()
        val key2 = GaeliumKeyGenerator.generate()
        val wifs = listOf(key1.privateKeyWif, key2.privateKeyWif)

        val plaintext = WalletPlaintext(version = 1, keys = wifs)
        val str = plaintext.toString()

        wifs.forEach { wif ->
            assertFalse(
                "toString() must not contain WIF '$wif'",
                str.contains(wif),
            )
        }

        // Sanity: toString contains safe fields.
        assertTrue(str.contains("version=1"))
        assertTrue(str.contains("keyCount=2"))
    }
}
