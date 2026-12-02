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
import io.gaelium.wallet.tx.TxDetail
import io.gaelium.wallet.util.ScriptHashUtil
import io.gaelium.wallet.wallet.Wallet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Loads the detail of one transaction. Injectable for deterministic tests. */
fun interface TxDetailFetcher {
    suspend fun fetch(txid: String, scripthash: String, address: String): TxDetail
}

class TxDetailViewModel(
    private val txid: String,
    private val walletStateHolder: WalletStateHolder,
    private val service: TransactionHistoryService,
    private val fetcher: TxDetailFetcher = TxDetailFetcher { id, scripthash, address ->
        service.fetchDetail(id, scripthash, address)
    },
) : ViewModel() {

    private val _state = MutableStateFlow<TxDetailUiState>(TxDetailUiState.Loading)
    val state: StateFlow<TxDetailUiState> = _state.asStateFlow()

    private var loadJob: Job? = null

    init {
        val ws = walletStateHolder.state.value
        if (ws !is WalletState.Unlocked) {
            _state.value = TxDetailUiState.Error(WALLET_LOCKED_MESSAGE)
        } else {
            val wallet = ws.wallet
            val account = ws.activeAccount
            loadJob = viewModelScope.launch {
                val address = wallet.addressOf(account)
                val params = GaeliumMainNetParams.instance
                val scripthash = ScriptHashUtil.addressToScriptHash(address, params)

                val result = try {
                    Result.success(fetcher.fetch(txid, scripthash, address))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
                // Discard a result that arrives after a lock or a wallet change.
                if (!walletStateHolder.isUnlockedWith(wallet, account)) return@launch
                _state.value = result.fold(
                    onSuccess = { TxDetailUiState.Loaded(it) },
                    onFailure = {
                        TxDetailUiState.Error(
                            if (it is io.gaelium.wallet.tx.InconsistentServerDataException) {
                                io.gaelium.wallet.tx.Amounts.DISPLAY_MESSAGE
                            } else {
                                it.message ?: "Failed to load transaction"
                            },
                        )
                    },
                )
            }
            observeLock(wallet, account)
        }
    }

    /** On lock, wallet change or account change: cancel the load and clear the displayed detail. */
    private fun observeLock(wallet: Wallet, account: Int) {
        viewModelScope.launch {
            walletStateHolder.state.collect { walletState ->
                val unlocked = walletState as? WalletState.Unlocked
                val same = unlocked?.wallet === wallet && unlocked?.activeAccount == account
                if (!same) {
                    loadJob?.cancel()
                    _state.value = TxDetailUiState.Error(WALLET_LOCKED_MESSAGE)
                }
            }
        }
    }

    companion object {
        internal const val WALLET_LOCKED_MESSAGE = "Wallet locked"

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
