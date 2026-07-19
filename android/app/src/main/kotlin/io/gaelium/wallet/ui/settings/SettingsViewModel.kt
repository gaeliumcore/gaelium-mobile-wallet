package io.gaelium.wallet.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.backup.WalletBackupService
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.OutputStream

class SettingsViewModel(
    private val walletStateHolder: WalletStateHolder,
    private val backupService: WalletBackupService,
) : ViewModel() {

    private val _uiState = MutableStateFlow<SettingsUiState>(SettingsUiState.Idle)
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    fun lockWallet() {
        walletStateHolder.lock()
    }

    fun suggestBackupFilename(): String {
        val name = (walletStateHolder.state.value as? WalletState.Unlocked)?.logicalName ?: "wallet"
        return backupService.suggestFilename(name)
    }

    fun writeBackup(outputStream: OutputStream) {
        _uiState.value = SettingsUiState.Exporting
        try {
            val backup = backupService.createBackup()
            val json = backupService.serializeBackup(backup)
            outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            _uiState.value = SettingsUiState.ExportSuccess(backup.walletName)
        } catch (e: Exception) {
            _uiState.value = SettingsUiState.ExportError(e.message ?: "Export failed")
        }
    }

    fun dismissFeedback() {
        _uiState.value = SettingsUiState.Idle
    }

    companion object {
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
