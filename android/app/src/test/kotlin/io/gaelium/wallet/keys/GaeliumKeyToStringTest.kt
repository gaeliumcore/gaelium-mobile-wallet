package io.gaelium.wallet.keys

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GaeliumKeyToStringTest {

    @Test
    fun `toString does not contain the WIF or private key hex`() {
        val key = GaeliumKeyGenerator.generate()
        val str = key.toString()

        assertFalse(
            "toString() must not contain the WIF",
            str.contains(key.privateKeyWif),
        )

        val privKeyHex = key.asECKey().privateKeyAsHex
        assertFalse(
            "toString() must not contain the private key hex",
            str.contains(privKeyHex),
        )

        // Sanity: toString contains the public address.
        assertTrue(
            "toString() should contain the public address",
            str.contains(key.address.toString()),
        )
    }
}
