package io.gaelium.wallet.ui.send

import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.tls.ServerFingerprint
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.state.bootstrapLegacyDev
import io.gaelium.wallet.testutil.LateResultGate
import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.tx.TipHeightSource
import io.gaelium.wallet.tx.UtxoSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class SendViewModelTest {

    @get:Rule val tmp = TemporaryFolder()

    private val testDispatcher = UnconfinedTestDispatcher()

    /** Stub ElectrumClient that never connects (sufficient for UI-only tests). */
    private fun stubElectrumClient(): ElectrumClient {
        val server = ServerFingerprint("stub", 50002, ByteArray(32))
        val factory = object : ConnectionFactory {
            override fun connect(server: ServerFingerprint) =
                throw java.io.IOException("stub")
        }
        return ElectrumClient(ServerPool(listOf(server)), factory, ioDispatcher = testDispatcher)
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
    fun `when wallet is Locked, walletLocked flag is true`() {
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        val vm = SendViewModel(holder, stubElectrumClient())

        assertTrue("walletLocked should be true", vm.uiState.value.walletLocked)
        assertEquals(0L, vm.uiState.value.availableSats)
    }

    @Test
    fun `when wallet is Unlocked, walletLocked flag is false`() {
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        @Suppress("DEPRECATION")
        holder.bootstrapLegacyDev()

        val vm = SendViewModel(holder, stubElectrumClient())

        assertFalse("walletLocked should be false", vm.uiState.value.walletLocked)
    }

    @Test
    fun `transition to Locked resets form`() {
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        @Suppress("DEPRECATION")
        holder.bootstrapLegacyDev()

        val vm = SendViewModel(holder, stubElectrumClient())
        assertFalse(vm.uiState.value.walletLocked)

        holder.lock()
        assertTrue("After lock, walletLocked should be true", vm.uiState.value.walletLocked)
    }

    @Test
    fun `validation works with Locked wallet`() {
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        val vm = SendViewModel(holder, stubElectrumClient())

        vm.onRecipientChange("not_a_valid_address")
        vm.onAmountChange("1.0")

        val state = vm.uiState.value
        assertTrue(
            "Should be Invalid for bad address",
            state.validation is SendUiState.Validation.Invalid,
        )
    }

    @Test
    fun `balance loaded after lock never reappears on the locked form`() {
        // The balance now comes from the coin scan (listunspent + tip).
        val gate = LateResultGate<List<Utxo>>()
        val holder = WalletStateHolder(tmp.root, testDispatcher)
        holder.bootstrapLegacyDev()

        val vm = SendViewModel(
            holder,
            stubElectrumClient(),
            utxoSource = UtxoSource { gate.await() },
            tipSource = TipHeightSource { 1_000L },
        )
        // Second load, started by dismissing a result (it was not tracked before).
        vm.onResultDismissed()
        assertTrue("Balance loads should be in flight", gate.callers >= 2)

        holder.lock()
        assertTrue(vm.uiState.value.walletLocked)
        assertTrue("Lock must cancel the balance loads", gate.allCallersCancelled())

        // An old, confirmed coin: it would count as available if shown.
        gate.release(listOf(Utxo("a".repeat(64), 0, height = 1, value = 700_000_000L)))

        assertTrue("Loads must have completed after the lock", gate.delivered >= 2)
        assertTrue("Form must stay locked", vm.uiState.value.walletLocked)
        assertEquals(
            "A balance loaded after the lock must not be shown",
            0L,
            vm.uiState.value.availableSats,
        )
    }
}
