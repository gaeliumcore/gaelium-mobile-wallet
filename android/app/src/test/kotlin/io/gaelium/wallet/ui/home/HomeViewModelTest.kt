package io.gaelium.wallet.ui.home

import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.electrum.ElectrumSubscriptionClient
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.pool.ServerPoolPersistence
import io.gaelium.wallet.network.tls.ServerFingerprint
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.state.bootstrapLegacyDev
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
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
        listOf(stubServer),
        object : ServerPoolPersistence {
            private var idx: Int? = 0
            override fun getPrimaryIndex(): Int? = idx
            override fun setPrimaryIndex(index: Int) { idx = index }
        },
    )

    private fun stubElectrumClient(): ElectrumClient =
        ElectrumClient(stubPool(), stubConnFactory)

    private fun noopSubscriptionClient(): ElectrumSubscriptionClient {
        return ElectrumSubscriptionClient(
            serverPool = stubPool(),
            connectionFactory = stubConnFactory,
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
    fun `when wallet is Locked, uiState is WalletLocked`() {
        val holder = WalletStateHolder(tmp.root)
        val vm = HomeViewModel(holder, stubElectrumClient(), noopSubscriptionClient())

        // With StandardTestDispatcher, coroutines don't run until advanced.
        // Initial state should be WalletLocked (default).
        val state = vm.uiState.value
        assertTrue("State should be WalletLocked", state is HomeUiState.WalletLocked)
    }

    @Test
    fun `when wallet is Unlocked, collect triggers balance fetch`() {
        val holder = WalletStateHolder(tmp.root)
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
        val holder = WalletStateHolder(tmp.root)
        val vm = HomeViewModel(holder, stubElectrumClient(), noopSubscriptionClient())

        vm.refresh()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state is HomeUiState.WalletLocked)
    }

    @Test
    fun `transition from Unlocked to Locked resets to WalletLocked`() {
        val holder = WalletStateHolder(tmp.root)
        @Suppress("DEPRECATION")
        holder.bootstrapLegacyDev()

        val vm = HomeViewModel(holder, stubElectrumClient(), noopSubscriptionClient())
        testDispatcher.scheduler.advanceUntilIdle()

        // Should be fetching balance (Error or Loading because no network).
        assertTrue(
            "After unlock, state should not be WalletLocked but got ${vm.uiState.value}",
            vm.uiState.value !is HomeUiState.WalletLocked,
        )

        // Lock the wallet.
        holder.lock()
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(
            "After lock, state should be WalletLocked",
            vm.uiState.value is HomeUiState.WalletLocked,
        )
    }
}
