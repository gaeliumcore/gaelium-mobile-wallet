package io.gaelium.wallet.ui.create

import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import kotlinx.coroutines.Dispatchers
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
class CreateWalletViewModelTest {

    @get:Rule val tmp = TemporaryFolder()

    private val testDispatcher = UnconfinedTestDispatcher()

    private lateinit var holder: WalletStateHolder

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        holder = WalletStateHolder(tmp.root, testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial state is Idle`() {
        val vm = CreateWalletViewModel(holder)
        assertEquals(CreateWalletUiState.Idle, vm.uiState.value)
    }

    @Test
    fun `create with empty name yields Error`() {
        val vm = CreateWalletViewModel(holder)

        vm.create("", "abcdefghij".toCharArray(), "abcdefghij".toCharArray())

        val state = vm.uiState.value
        assertTrue(state is CreateWalletUiState.Error)
        assertEquals("Wallet name cannot be empty", (state as CreateWalletUiState.Error).message)
    }

    @Test
    fun `create with whitespace-only name yields Error`() {
        val vm = CreateWalletViewModel(holder)

        vm.create("   ", "abcdefghij".toCharArray(), "abcdefghij".toCharArray())

        val state = vm.uiState.value
        assertTrue(state is CreateWalletUiState.Error)
        assertEquals("Wallet name cannot be empty", (state as CreateWalletUiState.Error).message)
    }

    @Test
    fun `create with short password yields Error`() {
        val vm = CreateWalletViewModel(holder)

        vm.create("my-wallet", "123456789".toCharArray(), "123456789".toCharArray())

        val state = vm.uiState.value
        assertTrue(state is CreateWalletUiState.Error)
        assertEquals(
            "Password must be at least 10 characters",
            (state as CreateWalletUiState.Error).message,
        )
    }

    @Test
    fun `create with mismatched passwords yields Error`() {
        val vm = CreateWalletViewModel(holder)

        vm.create("my-wallet", "abcdefghij".toCharArray(), "abcdefghik".toCharArray())

        val state = vm.uiState.value
        assertTrue(state is CreateWalletUiState.Error)
        assertEquals("Passwords do not match", (state as CreateWalletUiState.Error).message)
    }

    @Test
    fun `create with valid inputs yields Success and state is Unlocked`() {
        val vm = CreateWalletViewModel(holder)

        vm.create("my-wallet", "abcdefghij".toCharArray(), "abcdefghij".toCharArray())

        assertEquals(CreateWalletUiState.Success, vm.uiState.value)
        val walletState = holder.state.value
        assertTrue("Should be Unlocked", walletState is WalletState.Unlocked)
        assertEquals("my-wallet", (walletState as WalletState.Unlocked).logicalName)
    }

    @Test
    fun `passwords are zeroed after successful create`() {
        val vm = CreateWalletViewModel(holder)
        val pw = "abcdefghij".toCharArray()
        val confirm = "abcdefghij".toCharArray()

        vm.create("my-wallet", pw, confirm)

        assertTrue("Password should be zeroed", pw.all { it == '\u0000' })
        assertTrue("Confirm should be zeroed", confirm.all { it == '\u0000' })
    }

    @Test
    fun `passwords are zeroed after validation failure`() {
        val vm = CreateWalletViewModel(holder)
        val pw = "abcdefghij".toCharArray()
        val confirm = "different0".toCharArray()

        vm.create("my-wallet", pw, confirm)

        assertTrue("Password should be zeroed", pw.all { it == '\u0000' })
        assertTrue("Confirm should be zeroed", confirm.all { it == '\u0000' })
    }
}
