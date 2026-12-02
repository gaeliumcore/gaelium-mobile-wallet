package io.gaelium.wallet.ui.home

import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.electrum.ElectrumSubscriptionClient
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.tls.ServerFingerprint
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.state.bootstrapLegacyDev
import io.gaelium.wallet.testutil.LateResultGate
import io.gaelium.wallet.tx.HistoryFetcher
import io.gaelium.wallet.tx.HistoryPage
import io.gaelium.wallet.tx.TxDirection
import io.gaelium.wallet.tx.TxSummary
import io.gaelium.wallet.tx.CoinSummary
import io.gaelium.wallet.ui.common.CoinSummarySource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    @get:Rule val tmp = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()

    /**
     * Subscription client that won't spin in an infinite reconnect loop
     * and won't leave background read-loop threads running between tests.
     */
    private val stubServer = ServerFingerprint("stub", 50002, ByteArray(32))
    private val stubConnFactory = object : ConnectionFactory {
        override fun connect(server: ServerFingerprint) =
            throw java.io.IOException("stub")
    }

    private fun stubPool() = ServerPool(
        listOf(stubServer)
    )

    private fun stubElectrumClient(): ElectrumClient =
        ElectrumClient(stubPool(), stubConnFactory, ioDispatcher = testDispatcher)

    private fun noopSubscriptionClient(): ElectrumSubscriptionClient {
        return ElectrumSubscriptionClient(
            serverPool = stubPool(),
            connectionFactory = stubConnFactory,
            autoReconnect = false,
            transportFactory = { _ -> throw java.io.IOException("noop") },
            ioDispatcher = testDispatcher,
        )
    }

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `when wallet is Locked, uiState is WalletLocked`() {
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        val vm = HomeViewModel(holder, stubElectrumClient(), noopSubscriptionClient())

        // With StandardTestDispatcher, coroutines don't run until advanced.
        // Initial state should be WalletLocked (default).
        val state = vm.uiState.value
        assertTrue("State should be WalletLocked", state is HomeUiState.WalletLocked)
    }

    @Test
    fun `when wallet is Unlocked, collect triggers balance fetch`() {
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        @Suppress("DEPRECATION")
        holder.bootstrapLegacyDev()

        val vm = HomeViewModel(holder, stubElectrumClient(), noopSubscriptionClient())

        // Advance the dispatcher so the init block's collect runs.
        testDispatcher.scheduler.advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(
            "State should not be WalletLocked after unlock, but got $state",
            state !is HomeUiState.WalletLocked,
        )
    }

    @Test
    fun `refresh on Locked wallet produces WalletLocked`() {
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        val vm = HomeViewModel(holder, stubElectrumClient(), noopSubscriptionClient())

        vm.refresh()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state is HomeUiState.WalletLocked)
    }

    @Test
    fun `transition from Unlocked to Locked resets to WalletLocked`() {
        // Deterministic version: loads are held by gates controlled by the
        // test, no real network or IO thread is involved.
        val balanceGate = LateResultGate<CoinSummary>()
        val historyGate = LateResultGate<HistoryPage>()
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        holder.bootstrapLegacyDev()

        val vm = gatedViewModel(holder, balanceGate, historyGate)
        testDispatcher.scheduler.advanceUntilIdle()

        // Unlocked: balance load in flight, so not WalletLocked.
        assertTrue(
            "After unlock, state should not be WalletLocked but got ${vm.uiState.value}",
            vm.uiState.value !is HomeUiState.WalletLocked,
        )
        assertTrue("Balance load should be in flight", balanceGate.callers > 0)

        // Lock the wallet.
        holder.lock()
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(
            "After lock, state should be WalletLocked",
            vm.uiState.value is HomeUiState.WalletLocked,
        )
        assertTrue("Lock must cancel the balance loads", balanceGate.allCallersCancelled())

        // The pending loads now finish: the lock must still hold.
        balanceGate.release(summaryOf(spendable = 123_456_789L))
        historyGate.release(HistoryPage(listOf(sampleTx()), 1))
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue("Loads must have completed after the lock", balanceGate.delivered > 0)
        assertTrue(
            "After late results, state should still be WalletLocked but got ${vm.uiState.value}",
            vm.uiState.value is HomeUiState.WalletLocked,
        )
    }

    @Test
    fun `balance and transactions loaded after lock never replace the locked state`() {
        val balanceGate = LateResultGate<CoinSummary>()
        val historyGate = LateResultGate<HistoryPage>()
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        holder.bootstrapLegacyDev()

        val vm = gatedViewModel(holder, balanceGate, historyGate)
        testDispatcher.scheduler.advanceUntilIdle()
        vm.refresh()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue("Loads should be in flight", balanceGate.callers > 0 && historyGate.callers > 0)

        holder.lock()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue("Lock must cancel the balance loads", balanceGate.allCallersCancelled())
        assertTrue("Lock must cancel the history loads", historyGate.allCallersCancelled())

        balanceGate.release(summaryOf(spendable = 500_000_000L, pending = 10L))
        historyGate.release(HistoryPage(listOf(sampleTx()), 1))
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue("Loads must have completed after the lock", balanceGate.delivered > 0)
        assertTrue("Loads must have completed after the lock", historyGate.delivered > 0)
        assertEquals(HomeUiState.WalletLocked, vm.uiState.value)
        assertEquals(emptyList<TxSummary>(), vm.recentTxs.value)
    }

    private fun gatedViewModel(
        holder: WalletStateHolder,
        balanceGate: LateResultGate<CoinSummary>,
        historyGate: LateResultGate<HistoryPage>,
    ) = HomeViewModel(
        walletStateHolder = holder,
        electrumClient = stubElectrumClient(),
        subscriptionClient = noopSubscriptionClient(),
        summarySource = CoinSummarySource { balanceGate.await() },
        historyFetcher = HistoryFetcher { _, _, _, _ -> historyGate.await() },
    )

    private fun summaryOf(spendable: Long = 0, pending: Long = 0, maturing: Long = 0): CoinSummary {
        fun coin(n: Int, v: Long) = io.gaelium.wallet.electrum.Utxo(String.format("%064x", n), 0, 100, v)
        return CoinSummary(
            spendable = if (spendable != 0L) listOf(coin(1, spendable)) else emptyList(),
            pending = if (pending != 0L) listOf(coin(2, pending)) else emptyList(),
            maturing = if (maturing != 0L) listOf(coin(3, maturing)) else emptyList(),
        )
    }

    private fun sampleTx() = TxSummary(
        txid = "b".repeat(64),
        direction = TxDirection.Received,
        netAmountSats = 1_000L,
        feeSats = -1L,
        counterpartyAddress = "unknown",
        confirmations = 1,
        blockHeight = 1,
        timestamp = 0L,
    )
}
