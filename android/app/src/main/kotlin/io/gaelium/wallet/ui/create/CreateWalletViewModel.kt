package io.gaelium.wallet.ui.create

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.ui.common.MIN_PASSWORD_LENGTH
import io.gaelium.wallet.ui.common.zeroAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class CreateWalletViewModel(
    private val walletStateHolder: WalletStateHolder,
) : ViewModel() {

    private val _uiState = MutableStateFlow<CreateWalletUiState>(CreateWalletUiState.Idle)
    val uiState: StateFlow<CreateWalletUiState> = _uiState.asStateFlow()

    fun create(name: String, password: CharArray, confirm: CharArray) {
        // Defensive validation (screen also validates, but VM does not trust input).
        if (name.trim().isEmpty()) {
            zeroAll(password, confirm)
            _uiState.value = CreateWalletUiState.Error("Wallet name cannot be empty")
            return
        }
        if (password.size < MIN_PASSWORD_LENGTH) {
            zeroAll(password, confirm)
            _uiState.value = CreateWalletUiState.Error("Password must be at least $MIN_PASSWORD_LENGTH characters")
            return
        }
        if (!password.contentEquals(confirm)) {
            zeroAll(password, confirm)
            _uiState.value = CreateWalletUiState.Error("Passwords do not match")
            return
        }

        _uiState.value = CreateWalletUiState.Loading

        viewModelScope.launch {
            try {
                walletStateHolder.createNew(name.trim(), password)
                _uiState.value = CreateWalletUiState.Success
            } catch (_: Exception) {
                _uiState.value = CreateWalletUiState.Error("Failed to create wallet")
            } finally {
                zeroAll(password, confirm)
            }
        }
    }

    companion object {

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                CreateWalletViewModel(walletStateHolder = app.walletStateHolder)
            }
        }
    }
}
