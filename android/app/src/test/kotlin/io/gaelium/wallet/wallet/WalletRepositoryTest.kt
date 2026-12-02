package io.gaelium.wallet.wallet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WalletRepositoryTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `exists returns false on a fresh directory`() {
        val repo = WalletRepository(tmp.root)
        assertFalse(repo.exists())
    }

    @Test
    fun `save then load roundtrips the wallet with the correct password`() {
        val repo = WalletRepository(tmp.root)
        val original = Wallet.createNew("mywallet")
        original.generateAndAppendKey()
        val originalAddresses = original.allAddresses()

        val password = "s0mething strong".toCharArray()
        repo.save(original, password)

        assertTrue("File must exist after save", repo.exists())

        val restored = repo.load(password)
        assertEquals(original.name, restored.name)
        assertEquals(original.keyCount, restored.keyCount)
        assertEquals(originalAddresses, restored.allAddresses())
    }

    @Test
    fun `load with wrong password throws DecryptionFailed`() {
        val repo = WalletRepository(tmp.root)
        val w = Wallet.createNew("mywallet")
        repo.save(w, "good".toCharArray())

        assertThrows(WalletException.DecryptionFailed::class.java) {
            repo.load("bad".toCharArray())
        }
    }

    @Test
    fun `load with no file throws NotFound`() {
        val repo = WalletRepository(tmp.root)
        assertThrows(WalletException.NotFound::class.java) {
            repo.load("whatever".toCharArray())
        }
    }

    @Test
    fun `the stored wallet only leaves through an explicit replacement that keeps it`() {
        // Replaces the former `delete removes the wallet` test: delete() was
        // removed on purpose, nothing in the repository deletes a wallet.
        val repo = WalletRepository(tmp.root)
        val first = Wallet.createNew("first")
        repo.save(first, "pw-first".toCharArray())
        assertTrue(repo.exists())
        assertFalse(repo.hasPreviousWallet())

        repo.replace(Wallet.createNew("second"), "pw-second".toCharArray())

        assertTrue(repo.exists())
        assertTrue(repo.hasPreviousWallet())
        assertEquals("second", repo.load("pw-second".toCharArray()).name)
    }
}
