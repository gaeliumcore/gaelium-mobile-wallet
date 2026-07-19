package io.gaelium.wallet.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.electrum.ElectrumSubscriptionClient
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.tx.TransactionHistoryService
import io.gaelium.wallet.tx.TxSummary
import io.gaelium.wallet.util.ScriptHashUtil
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class HomeViewModel(
    private val walletStateHolder: WalletStateHolder,
    private val electrumClient: ElectrumClient,
    private val subscriptionClient: ElectrumSubscriptionClient,
) : ViewModel() {

    private val _uiState = MutableStateFlow<HomeUiState>(HomeUiState.WalletLocked)
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val _recentTxs = MutableStateFlow<List<TxSummary>>(emptyList())
    val recentTxs: StateFlow<List<TxSummary>> = _recentTxs.asStateFlow()

    private val params = GaeliumMainNetParams.instance

    private val historyService = TransactionHistoryService(subscriptionClient)

    private var subscriptionJob: Job? = null

    init {
        viewModelScope.launch {
            walletStateHolder.state.collect { walletState ->
                subscriptionJob?.cancel()
                subscriptionClient.disconnect()

                when (walletState) {
                    is WalletState.Locked -> {
                        _uiState.value = HomeUiState.WalletLocked
                        _recentTxs.value = emptyList()
                    }
                    is WalletState.Unlocked -> {
                        startLiveBalance(walletState.wallet.defaultReceiveAddress)
                    }
                }
            }
        }
    }

    fun refresh() {
        val state = walletStateHolder.state.value
        if (state !is WalletState.Unlocked) {
            _uiState.value = HomeUiState.WalletLocked
            return
        }
        viewModelScope.launch {
            fetchBalance(state.wallet.defaultReceiveAddress)
            fetchRecentTxs(state.wallet.defaultReceiveAddress)
        }
    }

    override fun onCleared() {
        super.onCleared()
        subscriptionClient.disconnect()
    }

    private fun startLiveBalance(address: String) {
        _uiState.value = HomeUiState.Loading

        viewModelScope.launch {
            fetchBalance(address)
        }
        viewModelScope.launch {
            fetchRecentTxs(address)
        }

        val scripthash = ScriptHashUtil.addressToScriptHash(address, params)
        subscriptionClient.start(viewModelScope)

        subscriptionJob = viewModelScope.launch {
            subscriptionClient.watchScripthash(scripthash)
            fetchBalance(address)
            fetchRecentTxs(address)

            subscriptionClient.notifications.collect { notification ->
                if (notification.scripthash == scripthash) {
                    fetchBalance(address)
                    fetchRecentTxs(address)
                }
            }
        }
    }

    private suspend fun fetchBalance(address: String) {
        try {
            val balance = electrumClient.getBalanceForAddress(
                address = address,
                params = params,
            )
            _uiState.value = HomeUiState.Success(
                address = address,
                confirmedSats = balance.confirmed,
                unconfirmedSats = balance.unconfirmed,
            )
        } catch (e: Exception) {
            if (_uiState.value !is HomeUiState.Success) {
                _uiState.value = HomeUiState.Error(
                    message = e.message ?: "Unknown error while fetching balance",
                )
            }
        }
    }

    private suspend fun fetchRecentTxs(address: String) {
        try {
            val scripthash = ScriptHashUtil.addressToScriptHash(address, params)
            val page = historyService.fetchHistory(scripthash, address, RECENT_TX_COUNT, 0)
            _recentTxs.value = page.transactions
        } catch (_: Exception) {
            // Don't clear existing txs on transient failure
        }
    }

    companion object {
        private const val RECENT_TX_COUNT = 5

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                HomeViewModel(
                    walletStateHolder = app.walletStateHolder,
                    electrumClient = app.electrumClient,
                    subscriptionClient = app.subscriptionClient,
                )
            }
        }
    }
}
