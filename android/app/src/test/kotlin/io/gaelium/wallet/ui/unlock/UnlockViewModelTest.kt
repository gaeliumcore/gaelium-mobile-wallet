package io.gaelium.wallet.ui.unlock

import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class UnlockViewModelTest {

    @get:Rule val tmp = TemporaryFolder()

    private val testDispatcher = UnconfinedTestDispatcher()

    private lateinit var holder: WalletStateHolder
    private val testPassword = "correct-password"

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        holder = WalletStateHolder(tmp.root, testDispatcher)
        // Create a real persisted wallet for unlock tests.
        runBlocking { holder.createNew("test-wallet", testPassword.toCharArray()) }
        // Lock it so we can test unlock.
        holder.lock()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial state is Idle`() {
        val vm = UnlockViewModel(holder)
        assertEquals(UnlockUiState.Idle, vm.uiState.value)
    }

    @Test
    fun `unlock with correct password yields Success`() {
        val vm = UnlockViewModel(holder)

        vm.unlock(testPassword.toCharArray())

        assertEquals(UnlockUiState.Success, vm.uiState.value)
        assertTrue(
            "WalletState should be Unlocked",
            holder.state.value is WalletState.Unlocked,
        )
    }

    @Test
    fun `unlock with wrong password yields Error and state stays Locked`() {
        val vm = UnlockViewModel(holder)

        vm.unlock("wrong-password".toCharArray())

        val state = vm.uiState.value
        assertTrue("Should be Error", state is UnlockUiState.Error)
        assertEquals("Wrong password", (state as UnlockUiState.Error).message)
        assertTrue(
            "WalletState should remain Locked",
            holder.state.value is WalletState.Locked,
        )
    }

    @Test
    fun `unlock on empty repo yields Wallet not found`() {
        // Use a fresh directory with no persisted wallet.
        val emptyHolder = WalletStateHolder(tmp.newFolder("empty"), testDispatcher)
        val vm = UnlockViewModel(emptyHolder)

        vm.unlock("any-password".toCharArray())

        val state = vm.uiState.value
        assertTrue("Should be Error", state is UnlockUiState.Error)
        assertEquals("Wallet not found", (state as UnlockUiState.Error).message)
    }

    @Test
    fun `password CharArray is zeroed after successful unlock`() {
        val vm = UnlockViewModel(holder)
        val chars = testPassword.toCharArray()

        vm.unlock(chars)

        assertTrue(
            "Password array should be zeroed",
            chars.all { it == '\u0000' },
        )
    }

    @Test
    fun `password CharArray is zeroed after failed unlock`() {
        val vm = UnlockViewModel(holder)
        val chars = "wrong-password".toCharArray()

        vm.unlock(chars)

        assertTrue(
            "Password array should be zeroed even on failure",
            chars.all { it == '\u0000' },
        )
    }
}
