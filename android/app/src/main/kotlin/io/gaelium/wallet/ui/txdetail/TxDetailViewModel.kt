package io.gaelium.wallet.ui.txdetail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.tx.TransactionHistoryService
import io.gaelium.wallet.util.ScriptHashUtil
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class TxDetailViewModel(
    private val txid: String,
    private val walletStateHolder: WalletStateHolder,
    private val service: TransactionHistoryService,
) : ViewModel() {

    private val _state = MutableStateFlow<TxDetailUiState>(TxDetailUiState.Loading)
    val state: StateFlow<TxDetailUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val ws = walletStateHolder.state.value
            if (ws !is WalletState.Unlocked) {
                _state.value = TxDetailUiState.Error("Wallet locked")
                return@launch
            }
            val address = ws.wallet.defaultReceiveAddress
            val params = GaeliumMainNetParams.instance
            val scripthash = ScriptHashUtil.addressToScriptHash(address, params)

            try {
                val detail = service.fetchDetail(txid, scripthash, address)
                _state.value = TxDetailUiState.Loaded(detail)
            } catch (e: Exception) {
                _state.value = TxDetailUiState.Error(
                    e.message ?: "Failed to load transaction",
                )
            }
        }
    }

    companion object {
        fun factory(txid: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                TxDetailViewModel(
                    txid = txid,
                    walletStateHolder = app.walletStateHolder,
                    service = TransactionHistoryService(app.subscriptionClient),
                )
            }
        }
    }
}
