package io.gaelium.wallet.ui.receive

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.ui.util.QrGenerator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Receive screen ViewModel.
 *
 * Collects [WalletStateHolder.state] and generates a QR bitmap when
 * the wallet is unlocked.
 */
class ReceiveViewModel(
    private val walletStateHolder: WalletStateHolder,
) : ViewModel() {

    private val _uiState = MutableStateFlow<ReceiveUiState>(ReceiveUiState.Loading)
    val uiState: StateFlow<ReceiveUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            walletStateHolder.state.collect { walletState ->
                _uiState.value = when (walletState) {
                    is WalletState.Locked -> ReceiveUiState.WalletLocked
                    is WalletState.Unlocked -> {
                        val address = walletState.wallet.defaultReceiveAddress
                        ReceiveUiState.Ready(
                            address = address,
                            qrBitmap = QrGenerator.encodeToBitmap(address),
                        )
                    }
                }
            }
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                ReceiveViewModel(walletStateHolder = app.walletStateHolder)
            }
        }
    }
}
