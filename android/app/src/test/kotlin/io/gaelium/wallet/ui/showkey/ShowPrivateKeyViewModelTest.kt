package io.gaelium.wallet.ui.showkey

import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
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
class ShowPrivateKeyViewModelTest {

    @get:Rule val tmp = TemporaryFolder()

    private val testDispatcher = UnconfinedTestDispatcher()

    private lateinit var holder: WalletStateHolder
    private val testPassword = "correct-password"

    // Fake encoder returns null (JVM tests have no real android.graphics.Bitmap).
    // We only assert on the WIF string, never on the bitmap object in tests.
    private val fakeEncoder = QrBitmapEncoder { null }

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        holder = WalletStateHolder(tmp.root, testDispatcher)
        runBlocking { holder.createNew("test-wallet", testPassword.toCharArray()) }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial state is AuthRequired`() {
        val vm = ShowPrivateKeyViewModel(holder, fakeEncoder)
        assertEquals(ShowPrivateKeyUiState.AuthRequired, vm.uiState.value)
    }

    @Test
    fun `verifyAndReveal with correct password yields Revealed with matching WIF`() {
        val expectedWif = (holder.state.value as WalletState.Unlocked)
            .wallet.keyAt(0).privateKeyWif

        val vm = ShowPrivateKeyViewModel(holder, fakeEncoder)
        vm.verifyAndReveal(testPassword.toCharArray())

        val state = vm.uiState.value
        assertTrue("Should be Revealed", state is ShowPrivateKeyUiState.Revealed)
        assertEquals(expectedWif, (state as ShowPrivateKeyUiState.Revealed).wif)
    }

    @Test
    fun `verifyAndReveal with wrong password yields AuthError`() {
        val vm = ShowPrivateKeyViewModel(holder, fakeEncoder)
        vm.verifyAndReveal("wrong-password".toCharArray())

        val state = vm.uiState.value
        assertTrue("Should be AuthError", state is ShowPrivateKeyUiState.AuthError)
        assertEquals("Wrong password", (state as ShowPrivateKeyUiState.AuthError).message)
    }

    @Test
    fun `password is zeroed after verifyAndReveal success`() {
        val vm = ShowPrivateKeyViewModel(holder, fakeEncoder)
        val chars = testPassword.toCharArray()
        vm.verifyAndReveal(chars)

        assertTrue(
            "Password array should be zeroed after success",
            chars.all { it == '\u0000' },
        )
    }

    @Test
    fun `password is zeroed after verifyAndReveal failure`() {
        val vm = ShowPrivateKeyViewModel(holder, fakeEncoder)
        val chars = "wrong-password".toCharArray()
        vm.verifyAndReveal(chars)

        assertTrue(
            "Password array should be zeroed after failure",
            chars.all { it == '\u0000' },
        )
    }

    @Test
    fun `verifyAndReveal on Locked state yields AuthError`() {
        holder.lock()
        val vm = ShowPrivateKeyViewModel(holder, fakeEncoder)
        vm.verifyAndReveal("any-password".toCharArray())

        val state = vm.uiState.value
        assertTrue("Should be AuthError", state is ShowPrivateKeyUiState.AuthError)
    }

    @Test
    fun `revealed key is hidden as soon as the wallet is locked`() {
        val vm = ShowPrivateKeyViewModel(holder, fakeEncoder)
        vm.verifyAndReveal(testPassword.toCharArray())
        assertTrue("Should be Revealed", vm.uiState.value is ShowPrivateKeyUiState.Revealed)

        holder.lock()

        assertEquals(ShowPrivateKeyUiState.AuthRequired, vm.uiState.value)
    }

    @Test
    fun `password check finishing after lock never reveals the key`() {
        // Separate holder whose CPU work (PBKDF2) runs only when the test
        // advances its scheduler, so the lock happens deterministically
        // while the password is being verified.
        val cpu = StandardTestDispatcher(testDispatcher.scheduler)
        val slowHolder = WalletStateHolder(tmp.newFolder(), cpu)
        CoroutineScope(testDispatcher).launch {
            slowHolder.createNew("late-wallet", testPassword.toCharArray())
        }
        cpu.scheduler.advanceUntilIdle()
        assertTrue(slowHolder.state.value is WalletState.Unlocked)

        val vm = ShowPrivateKeyViewModel(slowHolder, fakeEncoder)
        vm.verifyAndReveal(testPassword.toCharArray())
        assertEquals(ShowPrivateKeyUiState.Verifying, vm.uiState.value)

        slowHolder.lock()
        cpu.scheduler.advanceUntilIdle()

        assertEquals(ShowPrivateKeyUiState.AuthRequired, vm.uiState.value)
    }
}
