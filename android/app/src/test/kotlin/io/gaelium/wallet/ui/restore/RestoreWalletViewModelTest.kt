package io.gaelium.wallet.ui.restore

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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class RestoreWalletViewModelTest {

    @get:Rule val tmp = TemporaryFolder()

    private val testDispatcher = UnconfinedTestDispatcher()
    private val testPassword = "restore-password"

    private lateinit var srcHolder: WalletStateHolder
    private lateinit var srcService: WalletBackupService
    private lateinit var backupJson: String

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)

        // Create a source wallet and export a backup JSON for tests.
        val srcDir = tmp.newFolder("src")
        srcHolder = WalletStateHolder(srcDir, testDispatcher)
        runBlocking { srcHolder.createNew("test-backup", testPassword.toCharArray()) }
        srcService = WalletBackupService(srcDir, srcHolder)
        val backup = srcService.createBackup()
        backupJson = srcService.serializeBackup(backup)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createVm(): RestoreWalletViewModel {
        val dstDir = tmp.newFolder()
        val dstHolder = WalletStateHolder(dstDir, testDispatcher)
        val dstService = WalletBackupService(dstDir, dstHolder)
        return RestoreWalletViewModel(dstHolder, dstService)
    }

    @Test
    fun `initial state is AwaitingFile`() {
        val vm = createVm()
        assertEquals(RestoreWalletUiState.AwaitingFile, vm.uiState.value)
    }

    @Test
    fun `onFileSelected with valid JSON yields FileLoaded`() {
        val vm = createVm()
        vm.onFileSelected(backupJson)

        val state = vm.uiState.value
        assertTrue("Should be FileLoaded", state is RestoreWalletUiState.FileLoaded)
        assertEquals("test-backup", (state as RestoreWalletUiState.FileLoaded).walletName)
    }

    @Test
    fun `onFileSelected with invalid JSON yields Error`() {
        val vm = createVm()
        vm.onFileSelected("not valid json")

        val state = vm.uiState.value
        assertTrue("Should be Error", state is RestoreWalletUiState.Error)
        assertEquals("Invalid backup file", (state as RestoreWalletUiState.Error).message)
    }

    @Test
    fun `restore with correct password yields Success`() {
        val dstDir = tmp.newFolder()
        val dstHolder = WalletStateHolder(dstDir, testDispatcher)
        val dstService = WalletBackupService(dstDir, dstHolder)
        val vm = RestoreWalletViewModel(dstHolder, dstService)

        vm.onFileSelected(backupJson)
        vm.restore(testPassword.toCharArray())

        assertEquals(RestoreWalletUiState.Success, vm.uiState.value)
        assertTrue(dstHolder.state.value is WalletState.Unlocked)
    }

    @Test
    fun `restore with wrong password yields Error`() {
        val vm = createVm()
        vm.onFileSelected(backupJson)
        vm.restore("wrong-password".toCharArray())

        val state = vm.uiState.value
        assertTrue("Should be Error", state is RestoreWalletUiState.Error)
        assertEquals("Wrong password", (state as RestoreWalletUiState.Error).message)
    }
}
