package io.gaelium.wallet.ui.history

import io.gaelium.wallet.electrum.ConnectionFactory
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
class HistoryViewModelTest {

    @get:Rule val tmp = TemporaryFolder()

    private val testDispatcher = UnconfinedTestDispatcher()

    private fun noopClient(): ElectrumSubscriptionClient {
        val pool = ServerPool(
            listOf(ServerFingerprint("stub", 50002, ByteArray(32)))
        )
        val factory = object : ConnectionFactory {
            override fun connect(server: ServerFingerprint) = throw java.io.IOException("stub")
        }
        return ElectrumSubscriptionClient(
            serverPool = pool,
            connectionFactory = factory,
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
    fun `locked wallet does not crash`() {
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        val vm = HistoryViewModel(holder, noopClient())
        // Wallet is locked, so loadInitial returns early
        // State should be Loading (initial value, no data loaded)
        val state = vm.state.value
        assertTrue(
            "State should be Loading when wallet is locked",
            state is HistoryUiState.Loading,
        )
    }

    @Test
    fun `unlocked wallet triggers loading state`() {
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        @Suppress("DEPRECATION")
        holder.bootstrapLegacyDev()

        val vm = HistoryViewModel(holder, noopClient())

        val state = vm.state.value
        // Deterministic now (test dispatcher): the failure is delivered.
        assertTrue(
            "State should be Error, got $state",
            state is HistoryUiState.Error,
        )
    }

    @Test
    fun `loadMore on non-Loaded state is no-op`() {
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        val vm = HistoryViewModel(holder, noopClient())

        // State is Loading (locked wallet)
        vm.loadMore()
        // Should not crash, state stays Loading
        assertTrue(vm.state.value is HistoryUiState.Loading)
    }

    @Test
    fun `refresh resets state`() {
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        val vm = HistoryViewModel(holder, noopClient())

        vm.refresh()
        // Should not crash
        assertTrue(
            vm.state.value is HistoryUiState.Loading || vm.state.value is HistoryUiState.Error,
        )
    }

    @Test
    fun `history loaded after lock never replaces the locked state`() {
        val gate = LateResultGate<HistoryPage>()
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        holder.bootstrapLegacyDev()

        val vm = HistoryViewModel(
            holder,
            noopClient(),
            fetcher = HistoryFetcher { _, _, _, _ -> gate.await() },
        )
        assertTrue("History load should be in flight", gate.callers > 0)

        holder.lock()
        assertTrue("Lock must cancel the history load", gate.allCallersCancelled())
        gate.release(HistoryPage(listOf(sampleTx()), 1))

        assertTrue("Load must have completed after the lock", gate.delivered > 0)
        assertEquals(
            HistoryUiState.Error(HistoryViewModel.WALLET_LOCKED_MESSAGE),
            vm.state.value,
        )
    }

    @Test
    fun `lock clears history that was already displayed`() {
        val gate = LateResultGate<HistoryPage>()
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        holder.bootstrapLegacyDev()

        val vm = HistoryViewModel(
            holder,
            noopClient(),
            fetcher = HistoryFetcher { _, _, _, _ -> gate.await() },
        )
        gate.release(HistoryPage(listOf(sampleTx()), 1))
        assertTrue("History should be displayed", vm.state.value is HistoryUiState.Loaded)

        holder.lock()

        assertEquals(
            HistoryUiState.Error(HistoryViewModel.WALLET_LOCKED_MESSAGE),
            vm.state.value,
        )
    }

    private fun sampleTx() = TxSummary(
        txid = "c".repeat(64),
        direction = TxDirection.Received,
        netAmountSats = 1_000L,
        feeSats = -1L,
        counterpartyAddress = "unknown",
        confirmations = 1,
        blockHeight = 1,
        timestamp = 0L,
    )
}
