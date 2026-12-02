package io.gaelium.wallet.ui.restore

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.backup.WalletBackupFile
import io.gaelium.wallet.backup.WalletBackupService
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.wallet.WalletException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class RestoreWalletViewModel(
    private val walletStateHolder: WalletStateHolder,
    private val backupService: WalletBackupService,
) : ViewModel() {

    private val _uiState = MutableStateFlow<RestoreWalletUiState>(RestoreWalletUiState.AwaitingFile)
    val uiState: StateFlow<RestoreWalletUiState> = _uiState.asStateFlow()

    private var parsedBackup: WalletBackupFile? = null

    /** True after a success that replaced a stored wallet (kept as previous). */
    var previousWalletKept: Boolean = false
        private set

    fun onFileSelected(json: String) {
        try {
            val backup = backupService.parseBackup(json)
            parsedBackup = backup
            _uiState.value = RestoreWalletUiState.FileLoaded(
                walletName = backup.walletName,
                exportedAt = backup.exportedAt,
            )
        } catch (_: Exception) {
            _uiState.value = RestoreWalletUiState.Error("Invalid backup file")
        }
    }

    /** The picked file cannot be a backup (too large to read). */
    fun onFileUnreadable() {
        parsedBackup = null
        _uiState.value = RestoreWalletUiState.Error("Invalid backup file")
    }

    fun restore(password: CharArray) {
        val backup = parsedBackup
        if (backup == null) {
            _uiState.value = RestoreWalletUiState.Error("No backup file loaded")
            password.fill('\u0000')
            return
        }

        _uiState.value = RestoreWalletUiState.Restoring

        viewModelScope.launch {
            try {
                val replacing = walletStateHolder.hasPersisted()
                // Replaces a stored wallet only if the replacement screen
                // issued an authorization; otherwise AlreadyExists.
                walletStateHolder.restoreFromBackup(backup, password)
                previousWalletKept = replacing
                _uiState.value = RestoreWalletUiState.Success
            } catch (_: WalletException.DecryptionFailed) {
                _uiState.value = RestoreWalletUiState.Error("Wrong password")
            } catch (_: WalletException.AlreadyExists) {
                _uiState.value = RestoreWalletUiState.Error(NOT_CONFIRMED_MESSAGE)
            } catch (_: WalletException.Corrupted) {
                _uiState.value = RestoreWalletUiState.Error(CORRUPTED_BACKUP_MESSAGE)
            } catch (_: Exception) {
                _uiState.value = RestoreWalletUiState.Error("Failed to restore backup")
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        walletStateHolder.clearReplacementAuthorization()
    }

    companion object {
        internal const val NOT_CONFIRMED_MESSAGE =
            "Replacing the current wallet was not confirmed. Go back and confirm first."
        internal const val CORRUPTED_BACKUP_MESSAGE =
            "This backup file is damaged and cannot be restored."
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                RestoreWalletViewModel(
                    walletStateHolder = app.walletStateHolder,
                    backupService = app.walletBackupService,
                )
            }
        }
    }
}
