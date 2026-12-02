package io.gaelium.wallet.ui.unlock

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
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** A damaged wallet file is reported distinctly from a wrong password. */
@OptIn(ExperimentalCoroutinesApi::class)
class UnlockCorruptedTest {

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

    @Test
    fun `a damaged file gives Corrupted, not wrong password, and nothing is written`() {
        val holder = WalletStateHolder(tmp.root, dispatcher)
        runBlocking { holder.createNew("w", "good-password".toCharArray()) }
        holder.lock()
        val file = File(tmp.root, "wallets/default.wallet")

        // Wrong password on a good file.
        val vm = UnlockViewModel(holder)
        vm.unlock("bad-password".toCharArray())
        val wrong = vm.uiState.value
        assertEquals(UnlockUiState.Error("Wrong password"), wrong)

        // Damaged file.
        val damaged = "{ damaged".toByteArray()
        file.writeBytes(damaged)
        val vm2 = UnlockViewModel(holder)
        vm2.unlock("good-password".toCharArray())

        assertEquals(UnlockUiState.Corrupted, vm2.uiState.value)
        assertNotEquals(wrong, vm2.uiState.value)
        assertFalse(holder.state.value is WalletState.Unlocked)
        assertArrayEquals("Damaged file left as is", damaged, file.readBytes())
    }
}
