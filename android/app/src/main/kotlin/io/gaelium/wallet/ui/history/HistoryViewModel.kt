package io.gaelium.wallet.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.electrum.ElectrumSubscriptionClient
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.tx.TransactionHistoryService
import io.gaelium.wallet.util.ScriptHashUtil
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class HistoryViewModel(
    private val walletStateHolder: WalletStateHolder,
    private val subscriptionClient: ElectrumSubscriptionClient,
    private val service: TransactionHistoryService =
        TransactionHistoryService(subscriptionClient),
) : ViewModel() {

    private val _state = MutableStateFlow<HistoryUiState>(HistoryUiState.Loading)
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    private val params = GaeliumMainNetParams.instance
    private var totalCount = 0
    private var currentOffset = 0

    init {
        loadInitial()
        observeNotifications()
    }

    fun loadInitial() {
        val ws = walletStateHolder.state.value
        if (ws !is WalletState.Unlocked) return
        val address = ws.wallet.defaultReceiveAddress
        val scripthash = ScriptHashUtil.addressToScriptHash(address, params)

        _state.value = HistoryUiState.Loading
        currentOffset = 0

        viewModelScope.launch {
            try {
                val page = service.fetchHistory(scripthash, address, PAGE_SIZE, 0)
                totalCount = page.totalCount
                currentOffset = page.transactions.size
                _state.value = HistoryUiState.Loaded(
                    transactions = page.transactions,
                    isLoadingMore = false,
                    hasMore = currentOffset < totalCount,
                )
            } catch (e: Exception) {
                _state.value = HistoryUiState.Error(
                    e.message ?: "Failed to load history",
                )
            }
        }
    }

    fun loadMore() {
        val current = _state.value
        if (current !is HistoryUiState.Loaded || current.isLoadingMore || !current.hasMore) return

        val ws = walletStateHolder.state.value
        if (ws !is WalletState.Unlocked) return
        val address = ws.wallet.defaultReceiveAddress
        val scripthash = ScriptHashUtil.addressToScriptHash(address, params)

        _state.value = current.copy(isLoadingMore = true)

        viewModelScope.launch {
            try {
                val page = service.fetchHistory(scripthash, address, PAGE_SIZE, currentOffset)
                totalCount = page.totalCount
                currentOffset += page.transactions.size
                _state.value = HistoryUiState.Loaded(
                    transactions = current.transactions + page.transactions,
                    isLoadingMore = false,
                    hasMore = currentOffset < totalCount,
                )
            } catch (e: Exception) {
                _state.value = current.copy(isLoadingMore = false)
            }
        }
    }

    fun refresh() {
        loadInitial()
    }

    private fun observeNotifications() {
        viewModelScope.launch {
            subscriptionClient.notifications.collect {
                loadInitial()
            }
        }
    }

    companion object {
        private const val PAGE_SIZE = 20

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                HistoryViewModel(
                    walletStateHolder = app.walletStateHolder,
                    subscriptionClient = app.subscriptionClient,
                )
            }
        }
    }
}
