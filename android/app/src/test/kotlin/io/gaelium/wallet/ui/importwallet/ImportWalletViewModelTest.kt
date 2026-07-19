package io.gaelium.wallet.ui.importwallet

import io.gaelium.wallet.keys.GaeliumKeyGenerator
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
class ImportWalletViewModelTest {

    @get:Rule val tmp = TemporaryFolder()

    private val testDispatcher = UnconfinedTestDispatcher()

    private lateinit var holder: WalletStateHolder
    private lateinit var validWif: String
    private lateinit var validAddress: String
    private val validPassword = "abcdefghij"

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        holder = WalletStateHolder(tmp.root, testDispatcher)
        // Generate a valid WIF for testing (no hardcoded secrets).
        val key = GaeliumKeyGenerator.generate()
        validWif = key.privateKeyWif
        validAddress = key.address.toString()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial state is Idle`() {
        val vm = ImportWalletViewModel(holder)
        assertEquals(ImportWalletUiState.Idle, vm.uiState.value)
    }

    @Test
    fun `import with empty name yields Error`() {
        val vm = ImportWalletViewModel(holder)

        vm.import("", validWif.toCharArray(), validPassword.toCharArray(), validPassword.toCharArray())

        val state = vm.uiState.value
        assertTrue(state is ImportWalletUiState.Error)
        assertEquals("Wallet name cannot be empty", (state as ImportWalletUiState.Error).message)
    }

    @Test
    fun `import with empty WIF yields Error`() {
        val vm = ImportWalletViewModel(holder)

        vm.import("my-wallet", CharArray(0), validPassword.toCharArray(), validPassword.toCharArray())

        val state = vm.uiState.value
        assertTrue(state is ImportWalletUiState.Error)
        assertEquals("Private key cannot be empty", (state as ImportWalletUiState.Error).message)
    }

    @Test
    fun `import with short password yields Error`() {
        val vm = ImportWalletViewModel(holder)

        vm.import("my-wallet", validWif.toCharArray(), "123456789".toCharArray(), "123456789".toCharArray())

        val state = vm.uiState.value
        assertTrue(state is ImportWalletUiState.Error)
        assertEquals(
            "Password must be at least 10 characters",
            (state as ImportWalletUiState.Error).message,
        )
    }

    @Test
    fun `import with mismatched passwords yields Error`() {
        val vm = ImportWalletViewModel(holder)

        vm.import("my-wallet", validWif.toCharArray(), validPassword.toCharArray(), "different0".toCharArray())

        val state = vm.uiState.value
        assertTrue(state is ImportWalletUiState.Error)
        assertEquals("Passwords do not match", (state as ImportWalletUiState.Error).message)
    }

    @Test
    fun `import with invalid WIF yields Error`() {
        val vm = ImportWalletViewModel(holder)

        vm.import(
            "my-wallet",
            "not_a_valid_wif".toCharArray(),
            validPassword.toCharArray(),
            validPassword.toCharArray(),
        )

        val state = vm.uiState.value
        assertTrue(state is ImportWalletUiState.Error)
        assertEquals("Invalid private key", (state as ImportWalletUiState.Error).message)
    }

    @Test
    fun `import with valid inputs yields Success and address matches WIF`() {
        val vm = ImportWalletViewModel(holder)

        vm.import(
            "my-wallet",
            validWif.toCharArray(),
            validPassword.toCharArray(),
            validPassword.toCharArray(),
        )

        assertEquals(ImportWalletUiState.Success, vm.uiState.value)
        val walletState = holder.state.value
        assertTrue("Should be Unlocked", walletState is WalletState.Unlocked)
        val unlocked = walletState as WalletState.Unlocked
        assertEquals("my-wallet", unlocked.logicalName)
        assertEquals(validAddress, unlocked.wallet.defaultReceiveAddress)
    }

    @Test
    fun `all CharArrays are zeroed after successful import`() {
        val vm = ImportWalletViewModel(holder)
        val wifChars = validWif.toCharArray()
        val pwChars = validPassword.toCharArray()
        val confirmChars = validPassword.toCharArray()

        vm.import("my-wallet", wifChars, pwChars, confirmChars)

        assertTrue("WIF should be zeroed", wifChars.all { it == '\u0000' })
        assertTrue("Password should be zeroed", pwChars.all { it == '\u0000' })
        assertTrue("Confirm should be zeroed", confirmChars.all { it == '\u0000' })
    }

    @Test
    fun `all CharArrays are zeroed after validation failure`() {
        val vm = ImportWalletViewModel(holder)
        val wifChars = validWif.toCharArray()
        val pwChars = validPassword.toCharArray()
        val confirmChars = "different0".toCharArray()

        vm.import("my-wallet", wifChars, pwChars, confirmChars)

        assertTrue("WIF should be zeroed", wifChars.all { it == '\u0000' })
        assertTrue("Password should be zeroed", pwChars.all { it == '\u0000' })
        assertTrue("Confirm should be zeroed", confirmChars.all { it == '\u0000' })
    }
}
