package io.gaelium.wallet.ui.txdetail

import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumSubscriptionClient
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.tls.ServerFingerprint
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.state.bootstrapLegacyDev
import io.gaelium.wallet.testutil.LateResultGate
import io.gaelium.wallet.tx.TransactionHistoryService
import io.gaelium.wallet.tx.TxDetail
import io.gaelium.wallet.tx.TxDirection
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
class TxDetailViewModelTest {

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
    fun `locked wallet produces error state`() {
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        val client = noopClient()
        val service = TransactionHistoryService(client)
        val vm = TxDetailViewModel("a".repeat(64), holder, service)

        val state = vm.state.value
        assertTrue(
            "State should be Error when wallet is locked",
            state is TxDetailUiState.Error,
        )
    }

    @Test
    fun `unlocked wallet with no server produces error`() {
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        @Suppress("DEPRECATION")
        holder.bootstrapLegacyDev()

        val client = noopClient()
        val service = TransactionHistoryService(client)
        val vm = TxDetailViewModel("a".repeat(64), holder, service)

        val state = vm.state.value
        // The network double runs on the test dispatcher, so the
        // failure is delivered before the test ends (it used to be Error OR
        // Loading, the error arriving later on a real IO thread).
        assertTrue(
            "State should be Error when no server is available, got $state",
            state is TxDetailUiState.Error,
        )
    }

    @Test
    fun `detail loaded after lock never replaces the locked state`() {
        val gate = LateResultGate<TxDetail>()
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        holder.bootstrapLegacyDev()

        val vm = TxDetailViewModel(
            "a".repeat(64),
            holder,
            TransactionHistoryService(noopClient()),
            fetcher = TxDetailFetcher { _, _, _ -> gate.await() },
        )
        assertTrue("Detail load should be in flight", gate.callers > 0)

        holder.lock()
        assertTrue("Lock must cancel the detail load", gate.allCallersCancelled())
        gate.release(sampleDetail())

        assertTrue("Load must have completed after the lock", gate.delivered > 0)
        assertEquals(
            TxDetailUiState.Error(TxDetailViewModel.WALLET_LOCKED_MESSAGE),
            vm.state.value,
        )
    }

    @Test
    fun `lock clears a detail that was already displayed`() {
        val gate = LateResultGate<TxDetail>()
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        holder.bootstrapLegacyDev()

        val vm = TxDetailViewModel(
            "a".repeat(64),
            holder,
            TransactionHistoryService(noopClient()),
            fetcher = TxDetailFetcher { _, _, _ -> gate.await() },
        )
        gate.release(sampleDetail())
        assertTrue("Detail should be displayed", vm.state.value is TxDetailUiState.Loaded)

        holder.lock()

        assertEquals(
            TxDetailUiState.Error(TxDetailViewModel.WALLET_LOCKED_MESSAGE),
            vm.state.value,
        )
    }

    private fun sampleDetail() = TxDetail(
        txid = "a".repeat(64),
        direction = TxDirection.Received,
        netAmountSats = 1_000L,
        feeSats = 0L,
        counterpartyAddress = "unknown",
        confirmations = 1,
        blockHeight = 1,
        timestamp = 0L,
        inputsCount = 1,
        outputsCount = 1,
        allInputAddresses = emptyList(),
        allOutputAddresses = emptyList(),
    )
}
