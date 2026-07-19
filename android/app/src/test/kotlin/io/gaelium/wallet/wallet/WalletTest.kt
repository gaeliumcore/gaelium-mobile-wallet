package io.gaelium.wallet.wallet

import io.gaelium.wallet.network.GaeliumMainNetParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WalletTest {

    @Test
    fun `createNew produces a wallet with a single G-prefixed address`() {
        val w = Wallet.createNew("mine")
        assertEquals(1, w.keyCount)
        assertTrue(w.defaultReceiveAddress.startsWith("G"))
    }

    @Test
    fun `generateAndAppendKey grows the wallet`() {
        val w = Wallet.createNew("mine")
        val idx = w.generateAndAppendKey()
        assertEquals(1, idx)
        assertEquals(2, w.keyCount)
        assertNotEquals(
            "First and second addresses must differ",
            w.keyAt(0).address.toString(),
            w.keyAt(1).address.toString(),
        )
    }

    @Test
    fun `snapshot roundtrip preserves all fields`() {
        val original = Wallet.createNew("test")
        original.generateAndAppendKey()
        original.defaultReceiveIndex = 1

        val snapshot = original.toSnapshot()
        val restored = Wallet.fromSnapshot(snapshot)

        assertEquals(original.name, restored.name)
        assertEquals(original.createdAt, restored.createdAt)
        assertEquals(original.keyCount, restored.keyCount)
        assertEquals(original.defaultReceiveIndex, restored.defaultReceiveIndex)
        assertEquals(
            original.defaultReceiveAddress,
            restored.defaultReceiveAddress,
        )
    }

    @Test
    fun `importWifAndAppendKey adds a foreign address`() {
        val donor = Wallet.createNew("donor")
        val donorWif = donor.keyAt(0).privateKeyWif
        val donorAddr = donor.keyAt(0).address.toString()

        val target = Wallet.createNew("target")
        val idx = target.importWifAndAppendKey(donorWif.toCharArray())

        assertEquals(1, idx)
        assertEquals(2, target.keyCount)
        assertEquals(donorAddr, target.keyAt(1).address.toString())
    }
}
