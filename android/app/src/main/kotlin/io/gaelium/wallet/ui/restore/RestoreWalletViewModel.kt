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
                walletStateHolder.restoreFromBackup(backup, password)
                _uiState.value = RestoreWalletUiState.Success
            } catch (_: WalletException.DecryptionFailed) {
                _uiState.value = RestoreWalletUiState.Error("Wrong password")
            } catch (_: Exception) {
                _uiState.value = RestoreWalletUiState.Error("Failed to restore backup")
            }
        }
    }

    companion object {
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
