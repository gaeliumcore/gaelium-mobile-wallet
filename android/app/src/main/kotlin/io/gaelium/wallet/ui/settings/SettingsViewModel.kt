package io.gaelium.wallet.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.backup.WalletBackupService
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsViewModel(
    private val walletStateHolder: WalletStateHolder,
    private val backupService: WalletBackupService,
    private val cpuDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Default,
    private val ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO,
) : ViewModel() {

    private val _uiState = MutableStateFlow<SettingsUiState>(SettingsUiState.Idle)
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    fun lockWallet() {
        walletStateHolder.lock()
    }

    private val _hasPreviousWallet = MutableStateFlow(walletStateHolder.hasPreviousWallet())

    /** "Restore previous wallet" is shown only when a copy exists. */
    val hasPreviousWallet: StateFlow<Boolean> = _hasPreviousWallet.asStateFlow()

    private val _restorePreviousError = MutableStateFlow<String?>(null)
    val restorePreviousError: StateFlow<String?> = _restorePreviousError.asStateFlow()

    /**
     * Exchanges the current wallet and the previous copy (nothing is lost:
     * the current one becomes the copy). The holder locks afterwards, and
     * [onRestored] leads to the unlock screen of the restored wallet.
     */
    fun restorePreviousWallet(onRestored: () -> Unit) {
        viewModelScope.launch {
            try {
                walletStateHolder.swapWithPreviousWallet()
                _restorePreviousError.value = null
                onRestored()
            } catch (_: Exception) {
                _restorePreviousError.value = RESTORE_PREVIOUS_FAILED_MESSAGE
            } finally {
                _hasPreviousWallet.value = walletStateHolder.hasPreviousWallet()
            }
        }
    }

    fun suggestBackupFilename(): String {
        val name = (walletStateHolder.state.value as? WalletState.Unlocked)?.logicalName ?: "wallet"
        return backupService.suggestFilename(name)
    }

    private val _exportFlow = MutableStateFlow<ExportFlow>(ExportFlow.None)
    val exportFlow: StateFlow<ExportFlow> = _exportFlow.asStateFlow()

    /** The checked backup waiting for the file picker; dropped once written or cancelled. */
    private var prepared: ByteArray? = null

    /** "Export encrypted backup": ask for the wallet password first. */
    fun startExport() {
        prepared = null
        _uiState.value = SettingsUiState.Idle
        _exportFlow.value = ExportFlow.AskPassword()
    }

    /**
     * The content is decrypted in memory with [password] before anything is
     * written. A wrong password asks again. [password] is zeroed.
     */
    fun confirmExportPassword(password: CharArray) {
        if (_exportFlow.value !is ExportFlow.AskPassword || password.isEmpty()) {
            password.fill('\u0000')
            return
        }
        _exportFlow.value = ExportFlow.Checking
        viewModelScope.launch {
            try {
                val backup = withContext(cpuDispatcher) { backupService.createVerifiedBackup(password) }
                prepared = backupService.serializeBackup(backup).toByteArray(Charsets.UTF_8)
                _exportFlow.value = ExportFlow.PickFile(suggestBackupFilename())
            } catch (_: io.gaelium.wallet.wallet.WalletException.DecryptionFailed) {
                _exportFlow.value = ExportFlow.AskPassword(WRONG_PASSWORD_MESSAGE)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _exportFlow.value = ExportFlow.None
                _uiState.value = SettingsUiState.ExportError(e.message ?: "Export failed")
            } finally {
                password.fill('\u0000')
            }
        }
    }

    /** The picker is open: the request is consumed. */
    fun filePickerShown() {
        if (_exportFlow.value is ExportFlow.PickFile) _exportFlow.value = ExportFlow.None
    }

    fun cancelExport() {
        if (_exportFlow.value == ExportFlow.Checking) return
        prepared = null
        _exportFlow.value = ExportFlow.None
    }

    /**
     * Writes the checked backup, then reads the chosen file back and
     * compares every byte. "Backup exported successfully" only if
     * they all match.
     */
    fun writeBackup(destination: io.gaelium.wallet.backup.BackupDestination) {
        val bytes = prepared ?: return
        prepared = null
        _uiState.value = SettingsUiState.Exporting
        viewModelScope.launch {
            _uiState.value = try {
                val verified = withContext(ioDispatcher) {
                    backupService.writeAndVerify(bytes, destination)
                }
                if (verified) {
                    SettingsUiState.ExportSuccess(suggestBackupFilename())
                } else {
                    SettingsUiState.ExportNotVerified
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                SettingsUiState.ExportError(e.message ?: "Export failed")
            }
        }
    }

    fun dismissFeedback() {
        _uiState.value = SettingsUiState.Idle
    }

    companion object {
        internal const val EXPORT_PASSWORD_TEXT =
            "Enter the wallet password. The backup is checked before and after it is written."
        internal const val WRONG_PASSWORD_MESSAGE = "Wrong password"
        internal const val EXPORT_NOT_VERIFIED_MESSAGE = "The backup could not be verified. Export it again."
        internal const val RESTORE_PREVIOUS_FAILED_MESSAGE =
            "The previous wallet could not be restored. Nothing was changed."
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                SettingsViewModel(
                    walletStateHolder = app.walletStateHolder,
                    backupService = app.walletBackupService,
                )
            }
        }
    }
}
