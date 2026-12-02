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
import io.gaelium.wallet.tx.HistoryFetcher
import io.gaelium.wallet.tx.TransactionHistoryService
import io.gaelium.wallet.util.ScriptHashUtil
import io.gaelium.wallet.wallet.Wallet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class HistoryViewModel(
    private val walletStateHolder: WalletStateHolder,
    private val subscriptionClient: ElectrumSubscriptionClient,
    private val service: TransactionHistoryService =
        TransactionHistoryService(subscriptionClient),
    private val fetcher: HistoryFetcher = HistoryFetcher { scripthash, address, limit, offset ->
        service.fetchHistory(scripthash, address, limit, offset)
    },
) : ViewModel() {

    private val _state = MutableStateFlow<HistoryUiState>(HistoryUiState.Loading)
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    private val params = GaeliumMainNetParams.instance
    private var totalCount = 0
    private var currentOffset = 0

    /** Parent of the loads of the current wallet session, cancelled on lock. */
    private var sessionJob: Job = newSessionJob()

    /** Wallet whose history is (being) displayed, null when none. */
    private var sessionWallet: Wallet? = null

    /** Account of [sessionWallet] whose history is displayed. */
    private var sessionAccount: Int = 0

    init {
        loadInitial()
        observeNotifications()
        observeLock()
    }

    fun loadInitial() {
        val ws = walletStateHolder.state.value
        if (ws !is WalletState.Unlocked) return
        val wallet = ws.wallet
        val account = ws.activeAccount
        sessionWallet = wallet
        sessionAccount = account
        val address = wallet.addressOf(account)
        val scripthash = ScriptHashUtil.addressToScriptHash(address, params)

        _state.value = HistoryUiState.Loading
        currentOffset = 0

        launchInSession {
            val result = try {
                Result.success(fetcher.fetch(scripthash, address, PAGE_SIZE, 0))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            // Discard anything that arrives after a lock or a wallet change.
            if (!walletStateHolder.isUnlockedWith(wallet, account)) return@launchInSession
            result.fold(
                onSuccess = { page ->
                    totalCount = page.totalCount
                    currentOffset = page.transactions.size
                    _state.value = HistoryUiState.Loaded(
                        transactions = page.transactions,
                        isLoadingMore = false,
                        hasMore = currentOffset < totalCount,
                    )
                },
                onFailure = { e ->
                    _state.value = HistoryUiState.Error(
                        if (e is io.gaelium.wallet.tx.InconsistentServerDataException) {
                            io.gaelium.wallet.tx.Amounts.DISPLAY_MESSAGE
                        } else {
                            e.message ?: "Failed to load history"
                        },
                    )
                },
            )
        }
    }

    fun loadMore() {
        val current = _state.value
        if (current !is HistoryUiState.Loaded || current.isLoadingMore || !current.hasMore) return

        val ws = walletStateHolder.state.value
        if (ws !is WalletState.Unlocked) return
        val wallet = ws.wallet
        val account = ws.activeAccount
        val address = wallet.addressOf(account)
        val scripthash = ScriptHashUtil.addressToScriptHash(address, params)

        _state.value = current.copy(isLoadingMore = true)

        launchInSession {
            val result = try {
                Result.success(fetcher.fetch(scripthash, address, PAGE_SIZE, currentOffset))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (!walletStateHolder.isUnlockedWith(wallet, account)) return@launchInSession
            result.fold(
                onSuccess = { page ->
                    totalCount = page.totalCount
                    currentOffset += page.transactions.size
                    _state.value = HistoryUiState.Loaded(
                        transactions = current.transactions + page.transactions,
                        isLoadingMore = false,
                        hasMore = currentOffset < totalCount,
                    )
                },
                onFailure = {
                    _state.value = current.copy(isLoadingMore = false)
                },
            )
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

    /**
     * On lock (or wallet change, or account change): cancel the loads in flight and clear the
     * displayed transactions. The wallet already in session is ignored, so
     * the initial value of the state flow does not trigger a second load.
     */
    private fun observeLock() {
        viewModelScope.launch {
            walletStateHolder.state.collect { walletState ->
                when (walletState) {
                    is WalletState.Locked -> {
                        if (sessionWallet == null) return@collect
                        sessionJob.cancel()
                        sessionJob = newSessionJob()
                        sessionWallet = null
                        totalCount = 0
                        currentOffset = 0
                        _state.value = HistoryUiState.Error(WALLET_LOCKED_MESSAGE)
                    }
                    is WalletState.Unlocked -> {
                        if (walletState.wallet === sessionWallet && walletState.activeAccount == sessionAccount) return@collect
                        sessionJob.cancel()
                        sessionJob = newSessionJob()
                        loadInitial()
                    }
                }
            }
        }
    }

    private fun newSessionJob(): Job = SupervisorJob(viewModelScope.coroutineContext[Job])

    private fun launchInSession(block: suspend CoroutineScope.() -> Unit): Job =
        viewModelScope.launch(sessionJob, block = block)

    companion object {
        private const val PAGE_SIZE = 20
        internal const val WALLET_LOCKED_MESSAGE = "Wallet locked"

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
