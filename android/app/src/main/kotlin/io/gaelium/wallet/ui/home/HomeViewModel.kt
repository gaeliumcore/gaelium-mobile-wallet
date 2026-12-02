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
import io.gaelium.wallet.tx.HistoryFetcher
import io.gaelium.wallet.tx.TransactionHistoryService
import io.gaelium.wallet.tx.TxSummary
import io.gaelium.wallet.tx.CoinbaseMemory
import io.gaelium.wallet.tx.InconsistentServerDataException
import io.gaelium.wallet.tx.Amounts
import io.gaelium.wallet.ui.common.CoinSummarySource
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

class HomeViewModel(
    private val walletStateHolder: WalletStateHolder,
    private val electrumClient: ElectrumClient,
    private val subscriptionClient: ElectrumSubscriptionClient,
    coinbaseMemory: CoinbaseMemory = CoinbaseMemory.None,
    /** Same calculation as Send: no second logic. */
    private val summarySource: CoinSummarySource = CoinSummarySource.fromElectrum(
        electrumClient,
        coinbaseMemory,
        CoinSummarySource.ownChangeRule(electrumClient, walletStateHolder),
    ),
    private val historyFetcher: HistoryFetcher = TransactionHistoryService(subscriptionClient).let { service ->
        HistoryFetcher { scripthash, address, limit, offset ->
            service.fetchHistory(scripthash, address, limit, offset)
        }
    },
) : ViewModel() {

    private val _uiState = MutableStateFlow<HomeUiState>(HomeUiState.WalletLocked)
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val _recentTxs = MutableStateFlow<List<TxSummary>>(emptyList())
    val recentTxs: StateFlow<List<TxSummary>> = _recentTxs.asStateFlow()

    private val params = GaeliumMainNetParams.instance

    /**
     * Parent of every job tied to the current wallet session (loads and the
     * live subscription). Cancelled and replaced on every wallet state change,
     * so nothing started for a wallet keeps running after it is locked.
     */
    private var sessionJob: Job = newSessionJob()

    init {
        viewModelScope.launch {
            walletStateHolder.state.collect { walletState ->
                sessionJob.cancel()
                sessionJob = newSessionJob()
                subscriptionClient.disconnect()

                when (walletState) {
                    is WalletState.Locked -> {
                        _uiState.value = HomeUiState.WalletLocked
                        _recentTxs.value = emptyList()
                    }
                    is WalletState.Unlocked -> {
                        // A change of active account restarts everything.
                        startLiveBalance(walletState.wallet, walletState.activeAccount)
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
        val wallet = state.wallet
        val account = state.activeAccount
        val address = wallet.addressOf(account)
        launchInSession {
            fetchBalance(wallet, account, address)
            fetchRecentTxs(wallet, account, address)
        }
    }

    override fun onCleared() {
        super.onCleared()
        subscriptionClient.disconnect()
    }

    private fun newSessionJob(): Job = SupervisorJob(viewModelScope.coroutineContext[Job])

    private fun launchInSession(block: suspend CoroutineScope.() -> Unit): Job =
        viewModelScope.launch(sessionJob, block = block)

    private fun startLiveBalance(wallet: Wallet, account: Int) {
        val address = wallet.addressOf(account)
        _uiState.value = HomeUiState.Loading

        launchInSession {
            fetchBalance(wallet, account, address)
        }
        launchInSession {
            fetchRecentTxs(wallet, account, address)
        }

        val scripthash = ScriptHashUtil.addressToScriptHash(address, params)
        subscriptionClient.start(viewModelScope)

        launchInSession {
            subscriptionClient.watchScripthash(scripthash)
            fetchBalance(wallet, account, address)
            fetchRecentTxs(wallet, account, address)

            subscriptionClient.notifications.collect { notification ->
                if (notification.scripthash == scripthash) {
                    fetchBalance(wallet, account, address)
                    fetchRecentTxs(wallet, account, address)
                }
            }
        }
    }

    /**
     * Every write below is preceded by [WalletStateHolder.isUnlockedWith]:
     * a result (or an error) that arrives after the wallet was locked or
     * replaced, or after another account became active, is discarded
     * without touching the displayed state.
     */
    private suspend fun fetchBalance(wallet: Wallet, account: Int, address: String) {
        val summary = try {
            summarySource.summaryFor(address)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!walletStateHolder.isUnlockedWith(wallet, account)) return
            if (e is InconsistentServerDataException) {
                // Never keep showing a balance the server can no longer back.
                _uiState.value = HomeUiState.Error(message = Amounts.DISPLAY_MESSAGE)
            } else if (_uiState.value !is HomeUiState.Success) {
                _uiState.value = HomeUiState.Error(
                    message = e.message ?: "Unknown error while fetching balance",
                )
            }
            return
        }
        if (!walletStateHolder.isUnlockedWith(wallet, account)) return
        _uiState.value = HomeUiState.Success(
            address = address,
            totalSats = summary.totalSats,
            pendingSats = summary.pendingSats,
            maturingSats = summary.maturingSats,
        )
    }

    private suspend fun fetchRecentTxs(wallet: Wallet, account: Int, address: String) {
        val page = try {
            val scripthash = ScriptHashUtil.addressToScriptHash(address, params)
            historyFetcher.fetch(scripthash, address, RECENT_TX_COUNT, 0)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Don't clear existing txs on transient failure
            return
        }
        if (!walletStateHolder.isUnlockedWith(wallet, account)) return
        _recentTxs.value = page.transactions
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
                    coinbaseMemory = app.coinbaseMemory,
                )
            }
        }
    }
}
