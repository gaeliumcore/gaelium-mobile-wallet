package io.gaelium.wallet.state

import io.gaelium.wallet.storage.WalletCrypto
import io.gaelium.wallet.wallet.Wallet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * On lock, what can be erased is erased and every
 * reference to the wallet is dropped. What cannot (bitcoinj's immutable
 * BigInteger, Strings) is a known limit, not claimed here.
 */
class KeyWipeOnLockTest {

    @get:Rule val tmp = TemporaryFolder()

    private val password = "a test password"

    private fun unlockedHolder(): Pair<WalletStateHolder, Wallet> = runBlocking {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        holder.createNew("wipe", password.toCharArray())
        holder.lock()
        holder.unlock(password.toCharArray())
        holder to (holder.state.value as WalletState.Unlocked).wallet
    }

    /** Every field of the holder, read by reflection: none may lead to a wallet. */
    private fun assertNoWalletReference(holder: WalletStateHolder) {
        for (field in WalletStateHolder::class.java.declaredFields) {
            field.isAccessible = true
            val value = field.get(holder) ?: continue
            assertFalse("field ${field.name} holds a Wallet", value is Wallet)
            if (value is StateFlow<*>) {
                assertFalse("field ${field.name} still exposes an unlocked wallet", value.value is WalletState.Unlocked)
            }
        }
    }

    private fun assertWiped(wallet: Wallet) {
        assertTrue(wallet.isWiped)
        assertEquals(0, wallet.keyCount)
        try {
            wallet.keyAt(0)
            fail("a locked wallet must not give its key")
        } catch (e: IllegalStateException) {
            assertEquals("Wallet is locked", e.message)
        }
        try {
            wallet.toSnapshot()
            fail("a locked wallet must not be serialized")
        } catch (_: IllegalStateException) {
        }
    }

    @Test
    fun `after lock the keys are released and the holder keeps no reference to the wallet`() {
        val (holder, wallet) = unlockedHolder()
        val address = wallet.defaultReceiveAddress
        assertEquals(1, wallet.keyCount)

        holder.lock()

        assertWiped(wallet)
        assertNoWalletReference(holder)
        // Public data stays readable for a screen being torn down.
        assertEquals(address, wallet.defaultReceiveAddress)
    }

    @Test
    fun `a swap to the previous wallet also wipes the wallet that was unlocked`() = runBlocking {
        val (holder, first) = unlockedHolder()
        holder.authorizeReplacementWithConfirmationWord(WalletStateHolder.REPLACEMENT_CONFIRMATION_WORD)
        holder.createNew("second", password.toCharArray())
        assertWiped(first) // replaced while unlocked
        val second = (holder.state.value as WalletState.Unlocked).wallet
        assertFalse(second.isWiped)

        holder.swapWithPreviousWallet()
        assertWiped(second)
        assertNoWalletReference(holder)
    }

    @Test
    fun `the derived AES key and the decrypted plaintext are zeroed after use`() {
        val (holder, _) = unlockedHolder()
        holder.lock()
        val seen = mutableListOf<Pair<String, ByteArray>>()
        WalletCrypto.wipeObserver = { label, bytes -> seen += label to bytes }
        try {
            runBlocking { holder.unlock(password.toCharArray()) }
        } finally {
            WalletCrypto.wipeObserver = null
        }
        val labels = seen.map { it.first }
        assertTrue(labels.toString(), WalletCrypto.WIPED_AES_KEY in labels && WalletCrypto.WIPED_PLAINTEXT in labels)
        seen.forEach { (label, bytes) ->
            assertTrue("$label not empty", bytes.isNotEmpty())
            assertTrue("$label still holds data", bytes.all { it == 0.toByte() })
        }
    }

    @Test
    fun `the password array is zeroed by unlock`() = runBlocking {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        holder.createNew("pw", password.toCharArray())
        holder.lock()
        val typed = password.toCharArray()
        holder.unlock(typed)
        assertTrue(typed.all { it == '\u0000' })
    }
}
