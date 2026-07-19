package io.gaelium.wallet.ui.unlock

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.wallet.WalletException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class UnlockViewModel(
    private val walletStateHolder: WalletStateHolder,
) : ViewModel() {

    private val _uiState = MutableStateFlow<UnlockUiState>(UnlockUiState.Idle)
    val uiState: StateFlow<UnlockUiState> = _uiState.asStateFlow()

    fun unlock(password: CharArray) {
        _uiState.value = UnlockUiState.Loading

        viewModelScope.launch {
            try {
                // Note: WalletStateHolder.unlock() also zeroes the password in
                // its own finally block, but we double-zero here to guarantee
                // cleanup even if the call never reaches WalletStateHolder.
                walletStateHolder.unlock(password)
                _uiState.value = UnlockUiState.Success
            } catch (_: WalletException.DecryptionFailed) {
                _uiState.value = UnlockUiState.Error("Wrong password")
            } catch (_: WalletException.NotFound) {
                _uiState.value = UnlockUiState.Error("Wallet not found")
            } catch (_: Exception) {
                _uiState.value = UnlockUiState.Error("Unlock failed")
            } finally {
                password.fill('\u0000')
            }
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                UnlockViewModel(walletStateHolder = app.walletStateHolder)
            }
        }
    }
}
