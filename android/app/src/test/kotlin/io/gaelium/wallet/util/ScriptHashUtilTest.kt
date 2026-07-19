package io.gaelium.wallet.util

import io.gaelium.wallet.network.GaeliumMainNetParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Pure unit tests for ScriptHashUtil. No network calls, no Electrum server
 * required. Runs in ~10 ms on any JVM.
 */
class ScriptHashUtilTest {

    private val params = GaeliumMainNetParams.instance

    @Test
    fun `treasury address converts to expected scripthash shape`() {
        val treasury = "GYJTXKSe2b5eVgY9xQZdXBR83xHpXtMrnj"
        val scripthash = ScriptHashUtil.addressToScriptHash(treasury, params)

        println("[unit] Treasury scripthash = $scripthash")

        // Basic shape checks: 64 lowercase hex chars.
        assertEquals("Scripthash length must be 64 chars (32 bytes hex)", 64, scripthash.length)
        assert(scripthash.all { it in '0'..'9' || it in 'a'..'f' }) {
            "Scripthash must be lowercase hex, got: $scripthash"
        }
    }

    @Test
    fun `deterministic conversion produces the same output twice`() {
        val addr = "GYJTXKSe2b5eVgY9xQZdXBR83xHpXtMrnj"
        val h1 = ScriptHashUtil.addressToScriptHash(addr, params)
        val h2 = ScriptHashUtil.addressToScriptHash(addr, params)
        assertEquals(h1, h2)
    }

    @Test
    fun `malformed address throws IllegalArgumentException`() {
        assertThrows(IllegalArgumentException::class.java) {
            ScriptHashUtil.addressToScriptHash("notAnAddress", params)
        }
    }

    @Test
    fun `bitcoin mainnet address rejected on gaelium network`() {
        // A well-known Bitcoin genesis coinbase address (starts with '1').
        // It has valid base58check but wrong version byte for Gaelium.
        assertThrows(IllegalArgumentException::class.java) {
            ScriptHashUtil.addressToScriptHash(
                "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa",
                params,
            )
        }
    }
}
