package io.gaelium.wallet.ui.settings

import io.gaelium.wallet.backup.BackupDestination
import io.gaelium.wallet.backup.WalletBackupService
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * The backup is decrypted in memory with the password
 * before it is written, and the chosen file is read back and compared byte
 * for byte. "Backup exported successfully" only if everything matches.
 * Keys generated on the fly.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BackupExportVerifyTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val password = "export-check-pw"

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    /** A file as a provider would store it: [keep] decides what is actually kept of each write. */
    private class FakeFile(
        private val keep: (ByteArray) -> ByteArray = { it },
        private val readable: Boolean = true,
    ) : BackupDestination {
        var stored = ByteArray(0)
        var writes = 0
        override fun openForWrite(): OutputStream = object : ByteArrayOutputStream() {
            override fun close() {
                super.close()
                writes++
                stored = keep(toByteArray())
            }
        }
        override fun openForRead(): InputStream? = if (readable) ByteArrayInputStream(stored) else null
    }

    private fun settings(): Pair<SettingsViewModel, WalletBackupService> {
        val holder = WalletStateHolder(tmp.root, dispatcher)
        runBlocking { holder.createNew("Main", password.toCharArray()) }
        val service = WalletBackupService(tmp.root, holder)
        return SettingsViewModel(holder, service, cpuDispatcher = dispatcher, ioDispatcher = dispatcher) to service
    }

    private fun exportWith(file: FakeFile, typed: String = password): SettingsViewModel {
        val (vm, _) = settings()
        vm.startExport()
        vm.confirmExportPassword(typed.toCharArray())
        if (vm.exportFlow.value is ExportFlow.PickFile) {
            vm.filePickerShown()
            vm.writeBackup(file)
        }
        return vm
    }

    @Test
    fun `a file read back identical is reported exported`() {
        val file = FakeFile()
        val vm = exportWith(file)
        assertTrue(vm.uiState.value is SettingsUiState.ExportSuccess)
        // What was written is a backup that parses and holds the encrypted wallet.
        val service = WalletBackupService(tmp.newFolder(), WalletStateHolder(tmp.newFolder(), dispatcher))
        val backup = service.parseBackup(String(file.stored, Charsets.UTF_8))
        assertEquals("Main", backup.walletName)
    }

    @Test
    fun `a truncated file is not reported exported`() {
        val vm = exportWith(FakeFile(keep = { it.copyOf(it.size / 2) }))
        assertEquals(SettingsUiState.ExportNotVerified, vm.uiState.value)
    }

    @Test
    fun `an empty file is not reported exported`() {
        val vm = exportWith(FakeFile(keep = { ByteArray(0) }))
        assertEquals(SettingsUiState.ExportNotVerified, vm.uiState.value)
    }

    @Test
    fun `a file longer than what was written is not reported exported`() {
        // "w" without truncation on some providers: the end of an older file remains.
        val vm = exportWith(FakeFile(keep = { it + "\n}old".toByteArray() }))
        assertEquals(SettingsUiState.ExportNotVerified, vm.uiState.value)
    }

    @Test
    fun `a single changed byte is not reported exported`() {
        val vm = exportWith(FakeFile(keep = { it.copyOf().also { b -> b[b.size / 2] = (b[b.size / 2] + 1).toByte() } }))
        assertEquals(SettingsUiState.ExportNotVerified, vm.uiState.value)
    }

    @Test
    fun `a file that cannot be opened again is not reported exported`() {
        val vm = exportWith(FakeFile(readable = false))
        assertEquals(SettingsUiState.ExportNotVerified, vm.uiState.value)
    }

    @Test
    fun `a wrong password writes nothing and asks again`() {
        val file = FakeFile()
        val vm = exportWith(file, typed = "not-the-password")
        assertEquals(ExportFlow.AskPassword(SettingsViewModel.WRONG_PASSWORD_MESSAGE), vm.exportFlow.value)
        assertEquals(0, file.writes)
        assertEquals(SettingsUiState.Idle, vm.uiState.value)
    }

    @Test
    fun `a cancelled picker writes nothing`() {
        val (vm, _) = settings()
        val file = FakeFile()
        vm.startExport()
        vm.confirmExportPassword(password.toCharArray())
        vm.filePickerShown()
        vm.cancelExport()
        vm.writeBackup(file)
        assertEquals(0, file.writes)
        assertEquals(ExportFlow.None, vm.exportFlow.value)
    }

    @Test
    fun `the texts`() {
        assertEquals("The backup could not be verified. Export it again.", SettingsViewModel.EXPORT_NOT_VERIFIED_MESSAGE)
    }
}
