package io.gaelium.wallet.ui.importwallet

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.wallet.WalletException
import io.gaelium.wallet.ui.common.MIN_PASSWORD_LENGTH
import io.gaelium.wallet.ui.common.zeroAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class ImportWalletViewModel(
    private val walletStateHolder: WalletStateHolder,
) : ViewModel() {

    private val _uiState = MutableStateFlow<ImportWalletUiState>(ImportWalletUiState.Idle)
    val uiState: StateFlow<ImportWalletUiState> = _uiState.asStateFlow()

    /** True after a success that replaced a stored wallet (kept as previous). */
    var previousWalletKept: Boolean = false
        private set

    fun import(name: String, wif: CharArray, password: CharArray, confirm: CharArray) {
        // Defensive validation — screen also validates via button state,
        // but the VM does not trust input.
        if (name.trim().isEmpty()) {
            zeroAll(wif, password, confirm)
            _uiState.value = ImportWalletUiState.Error("Wallet name cannot be empty")
            return
        }
        if (wif.isEmpty()) {
            zeroAll(wif, password, confirm)
            _uiState.value = ImportWalletUiState.Error("Private key cannot be empty")
            return
        }
        if (password.size < MIN_PASSWORD_LENGTH) {
            zeroAll(wif, password, confirm)
            _uiState.value = ImportWalletUiState.Error("Password must be at least $MIN_PASSWORD_LENGTH characters")
            return
        }
        if (!password.contentEquals(confirm)) {
            zeroAll(wif, password, confirm)
            _uiState.value = ImportWalletUiState.Error("Passwords do not match")
            return
        }

        _uiState.value = ImportWalletUiState.Loading

        viewModelScope.launch {
            try {
                val replacing = walletStateHolder.hasPersisted()
                // Replaces a stored wallet only if the replacement screen
                // issued an authorization; otherwise AlreadyExists.
                walletStateHolder.importFromWif(wif, name.trim(), password)
                previousWalletKept = replacing
                _uiState.value = ImportWalletUiState.Success
            } catch (_: WalletException.AlreadyExists) {
                _uiState.value = ImportWalletUiState.Error(NOT_CONFIRMED_MESSAGE)
            } catch (_: IllegalArgumentException) {
                _uiState.value = ImportWalletUiState.Error("Invalid private key")
            } catch (_: Exception) {
                _uiState.value = ImportWalletUiState.Error("Failed to import wallet")
            } finally {
                zeroAll(wif, password, confirm)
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

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                ImportWalletViewModel(walletStateHolder = app.walletStateHolder)
            }
        }
    }
}
