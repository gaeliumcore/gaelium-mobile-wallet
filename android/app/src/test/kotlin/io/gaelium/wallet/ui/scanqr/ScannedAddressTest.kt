package io.gaelium.wallet.ui.scanqr

import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The same inputs as the iOS tests of ScannedAddress
 * (mirror GaeliumWalletTests/ScanWiringTests.swift), the same outputs.
 * Addresses generated on the fly.
 */
class ScannedAddressTest {

    private val params = GaeliumMainNetParams.instance
    private fun address() = GaeliumKeyGenerator.generate(params).address.toString()

    @Test
    fun `a bare address is left alone`() {
        val a = address()
        assertEquals(a, ScannedAddress.clean(a))
    }

    @Test
    fun `whitespace and newlines are removed`() {
        val a = address()
        assertEquals(a, ScannedAddress.clean("  $a\n"))
    }

    @Test
    fun `the URI scheme is stripped`() {
        val a = address()
        assertEquals(a, ScannedAddress.clean("gaelium:$a"))
    }

    @Test
    fun `the query is dropped`() {
        val a = address()
        assertEquals(a, ScannedAddress.clean("gaelium:$a?amount=1&label=Coffee"))
    }

    @Test
    fun `the scheme case does not matter`() {
        val a = address()
        assertEquals(a, ScannedAddress.clean("GAELIUM:$a"))
        assertEquals(a, ScannedAddress.clean("Gaelium:$a"))
    }

    @Test
    fun `the double slash form is accepted`() {
        val a = address()
        assertEquals(a, ScannedAddress.clean("gaelium://$a"))
    }

    @Test
    fun `a query without a scheme is also dropped`() {
        val a = address()
        assertEquals(a, ScannedAddress.clean("$a?amount=2"))
    }

    @Test
    fun `nonsense is returned trimmed rather than repaired`() {
        assertEquals("hello world", ScannedAddress.clean("  hello world \n"))
        assertEquals("", ScannedAddress.clean("gaelium:"))
        assertEquals("", ScannedAddress.clean(""))
    }
}
