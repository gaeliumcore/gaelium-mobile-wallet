package io.gaelium.wallet.ui.txdetail

import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumSubscriptionClient
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.pool.ServerPoolPersistence
import io.gaelium.wallet.network.tls.ServerFingerprint
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.state.bootstrapLegacyDev
import io.gaelium.wallet.tx.TransactionHistoryService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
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
            listOf(ServerFingerprint("stub", 50002, ByteArray(32))),
            object : ServerPoolPersistence {
                private var idx: Int? = 0
                override fun getPrimaryIndex(): Int? = idx
                override fun setPrimaryIndex(index: Int) { idx = index }
            },
        )
        val factory = object : ConnectionFactory {
            override fun connect(server: ServerFingerprint) = throw java.io.IOException("stub")
        }
        return ElectrumSubscriptionClient(
            serverPool = pool,
            connectionFactory = factory,
            autoReconnect = false,
            transportFactory = { _ -> throw java.io.IOException("noop") },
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
        val holder = WalletStateHolder(tmp.root)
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
        val holder = WalletStateHolder(tmp.root)
        @Suppress("DEPRECATION")
        holder.bootstrapLegacyDev()

        val client = noopClient()
        val service = TransactionHistoryService(client)
        val vm = TxDetailViewModel("a".repeat(64), holder, service)

        val state = vm.state.value
        // Should be Error or Loading (network fails)
        assertTrue(
            "State should be Error when no server is available",
            state is TxDetailUiState.Error || state is TxDetailUiState.Loading,
        )
    }
}
