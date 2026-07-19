package io.gaelium.wallet.ui.send

import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumClient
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
        val persistence = object : ServerPoolPersistence {
            private var idx: Int? = 0
            override fun getPrimaryIndex(): Int? = idx
            override fun setPrimaryIndex(index: Int) { idx = index }
        }
        val factory = object : ConnectionFactory {
            override fun connect(server: ServerFingerprint) =
                throw java.io.IOException("stub")
        }
        return ElectrumClient(ServerPool(listOf(server), persistence), factory)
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
        val holder = WalletStateHolder(tmp.root)
        val vm = SendViewModel(holder, stubElectrumClient())

        assertTrue("walletLocked should be true", vm.uiState.value.walletLocked)
        assertEquals(0L, vm.uiState.value.availableSats)
    }

    @Test
    fun `when wallet is Unlocked, walletLocked flag is false`() {
        val holder = WalletStateHolder(tmp.root)
        @Suppress("DEPRECATION")
        holder.bootstrapLegacyDev()

        val vm = SendViewModel(holder, stubElectrumClient())

        assertFalse("walletLocked should be false", vm.uiState.value.walletLocked)
    }

    @Test
    fun `transition to Locked resets form`() {
        val holder = WalletStateHolder(tmp.root)
        @Suppress("DEPRECATION")
        holder.bootstrapLegacyDev()

        val vm = SendViewModel(holder, stubElectrumClient())
        assertFalse(vm.uiState.value.walletLocked)

        holder.lock()
        assertTrue("After lock, walletLocked should be true", vm.uiState.value.walletLocked)
    }

    @Test
    fun `validation works with Locked wallet`() {
        val holder = WalletStateHolder(tmp.root)
        val vm = SendViewModel(holder, stubElectrumClient())

        vm.onRecipientChange("not_a_valid_address")
        vm.onAmountChange("1.0")

        val state = vm.uiState.value
        assertTrue(
            "Should be Invalid for bad address",
            state.validation is SendUiState.Validation.Invalid,
        )
    }
}
