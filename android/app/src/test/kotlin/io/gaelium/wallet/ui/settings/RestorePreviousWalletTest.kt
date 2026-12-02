package io.gaelium.wallet.ui.settings

import io.gaelium.wallet.backup.WalletBackupService
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Settings > Restore previous wallet. Keys generated on the fly. */
@OptIn(ExperimentalCoroutinesApi::class)
class RestorePreviousWalletTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val walletFile get() = File(tmp.root, "wallets/default.wallet")
    private val previousFile get() = File(tmp.root, "wallets/previous.wallet")

    private fun settings(holder: WalletStateHolder) =
        SettingsViewModel(holder, WalletBackupService(tmp.root, holder))

    @Test
    fun `the option is hidden when no previous wallet exists`() {
        val holder = WalletStateHolder(tmp.root, dispatcher)
        runBlocking { holder.createNew("only", "pw-only-123".toCharArray()) }
        assertFalse(settings(holder).hasPreviousWallet.value)
    }

    @Test
    fun `restore previous then restore again gives back both wallets intact`() {
        val holder = WalletStateHolder(tmp.root, dispatcher)
        runBlocking {
            holder.createNew("old", "old-password".toCharArray())
            holder.authorizeReplacementWithPassword("old-password".toCharArray())
            holder.createNew("new", "new-password".toCharArray())
        }
        val oldBytes = previousFile.readBytes()
        val newBytes = walletFile.readBytes()

        val vm = settings(holder)
        assertTrue("Option visible", vm.hasPreviousWallet.value)
        var restored = 0
        vm.restorePreviousWallet { restored++ }

        assertEquals(1, restored)
        assertEquals("Locked after the exchange", WalletState.Locked, holder.state.value)
        assertArrayEquals(oldBytes, walletFile.readBytes())
        assertArrayEquals(newBytes, previousFile.readBytes())
        assertTrue("The replaced one is now the copy", vm.hasPreviousWallet.value)
        runBlocking { holder.unlock("old-password".toCharArray()) }
        assertEquals("old", (holder.state.value as WalletState.Unlocked).wallet.name)

        // And back again.
        settings(holder).restorePreviousWallet { restored++ }
        assertEquals(2, restored)
        assertArrayEquals(newBytes, walletFile.readBytes())
        assertArrayEquals(oldBytes, previousFile.readBytes())
        runBlocking { holder.unlock("new-password".toCharArray()) }
        assertEquals("new", (holder.state.value as WalletState.Unlocked).wallet.name)
    }
}
