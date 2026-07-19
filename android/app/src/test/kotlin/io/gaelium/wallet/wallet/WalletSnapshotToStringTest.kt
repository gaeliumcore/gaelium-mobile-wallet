package io.gaelium.wallet.wallet

import io.gaelium.wallet.keys.GaeliumKeyGenerator
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WalletSnapshotToStringTest {

    @Test
    fun `toString does not contain any WIF from the snapshot`() {
        val key1 = GaeliumKeyGenerator.generate()
        val key2 = GaeliumKeyGenerator.generate()
        val wifs = listOf(key1.privateKeyWif, key2.privateKeyWif)

        val snapshot = WalletSnapshot(
            version = 1,
            name = "test-wallet",
            createdAt = 1234567890L,
            wifs = wifs,
            defaultReceiveIndex = 0,
            defaultChangeIndex = 0,
        )

        val str = snapshot.toString()

        wifs.forEach { wif ->
            assertFalse(
                "toString() must not contain WIF '$wif'",
                str.contains(wif),
            )
        }

        // Sanity: toString still contains the safe fields.
        assertTrue(str.contains("test-wallet"))
        assertTrue(str.contains("keyCount=2"))
    }
}
