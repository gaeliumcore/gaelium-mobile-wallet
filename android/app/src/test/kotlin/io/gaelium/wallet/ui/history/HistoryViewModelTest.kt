package io.gaelium.wallet.ui.history

import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumSubscriptionClient
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.pool.ServerPoolPersistence
import io.gaelium.wallet.network.tls.ServerFingerprint
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.state.bootstrapLegacyDev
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
class HistoryViewModelTest {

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
    fun `locked wallet does not crash`() {
        val holder = WalletStateHolder(tmp.root)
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
        val holder = WalletStateHolder(tmp.root)
        @Suppress("DEPRECATION")
        holder.bootstrapLegacyDev()

        val vm = HistoryViewModel(holder, noopClient())

        val state = vm.state.value
        // Will be Loading or Error (no real server), but not null
        assertTrue(
            "State should be Loading or Error",
            state is HistoryUiState.Loading || state is HistoryUiState.Error,
        )
    }

    @Test
    fun `loadMore on non-Loaded state is no-op`() {
        val holder = WalletStateHolder(tmp.root)
        val vm = HistoryViewModel(holder, noopClient())

        // State is Loading (locked wallet)
        vm.loadMore()
        // Should not crash, state stays Loading
        assertTrue(vm.state.value is HistoryUiState.Loading)
    }

    @Test
    fun `refresh resets state`() {
        val holder = WalletStateHolder(tmp.root)
        val vm = HistoryViewModel(holder, noopClient())

        vm.refresh()
        // Should not crash
        assertTrue(
            vm.state.value is HistoryUiState.Loading || vm.state.value is HistoryUiState.Error,
        )
    }
}
