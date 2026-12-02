package io.gaelium.wallet.keys

import io.gaelium.wallet.network.GaeliumMainNetParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure unit tests for GaeliumKeyGenerator. No network required, no filesystem.
 */
class GaeliumKeyGeneratorTest {

    private val params = GaeliumMainNetParams.instance

    @Test
    fun `generate produces a fresh key with a G-prefixed address`() {
        val key = GaeliumKeyGenerator.generate(params)
        val addr = key.address.toString()

        println("[unit] fresh address = $addr")
        println("[unit] fresh WIF     = ${key.privateKeyWif.take(10)}... (truncated for log)")

        assertTrue("Address must start with G (got '$addr')", addr.startsWith("G"))
        assertTrue("Address should be 34 chars", addr.length in 33..35)
    }

    @Test
    fun `generate twice produces two different keys`() {
        val k1 = GaeliumKeyGenerator.generate(params)
        val k2 = GaeliumKeyGenerator.generate(params)

        assertNotEquals(
            "Two fresh generations must produce different keys",
            k1.address.toString(),
            k2.address.toString(),
        )
        assertNotEquals(
            "Two fresh generations must produce different WIFs",
            k1.privateKeyWif,
            k2.privateKeyWif,
        )
    }

    @Test
    fun `roundtrip generate then fromWif produces the same key`() {
        val original = GaeliumKeyGenerator.generate(params)
        val reimported = GaeliumKeyGenerator.fromWif(original.privateKeyWif.toCharArray(), params)

        assertEquals(
            "WIF roundtrip should preserve the address",
            original.address.toString(),
            reimported.address.toString(),
        )
        assertEquals(
            "WIF roundtrip should preserve the public key",
            original.publicKeyHex,
            reimported.publicKeyHex,
        )
    }

    @Test
    fun `fromWif rejects malformed WIF`() {
        assertThrows(IllegalArgumentException::class.java) {
            GaeliumKeyGenerator.fromWif("not-a-wif-string".toCharArray(), params)
        }
    }

    @Test
    fun `fromWif rejects a Bitcoin WIF on Gaelium network`() {
        // Public test vector: Bitcoin mainnet WIF of private key 1 (no funds).
        // Valid checksum but wrong network prefix for Gaelium.
        val bitcoinWif = "KwDiBf89QgGbjEhKnhXJuH7LrciVrZi3qYjgd9M7rFU73sVHnoWn"
        assertThrows(IllegalArgumentException::class.java) {
            GaeliumKeyGenerator.fromWif(bitcoinWif.toCharArray(), params)
        }
    }

    @Test
    fun `fromWif accepts CharArray and produces correct key`() {
        val original = GaeliumKeyGenerator.generate(params)
        val wifChars = original.privateKeyWif.toCharArray()
        val reimported = GaeliumKeyGenerator.fromWif(wifChars, params)

        assertEquals(original.address.toString(), reimported.address.toString())
    }

    @Test
    fun `fromWif with empty CharArray throws`() {
        assertThrows(IllegalArgumentException::class.java) {
            GaeliumKeyGenerator.fromWif(CharArray(0), params)
        }
    }
}
