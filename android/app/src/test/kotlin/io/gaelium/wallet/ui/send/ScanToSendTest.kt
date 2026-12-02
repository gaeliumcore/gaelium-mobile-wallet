package io.gaelium.wallet.ui.send

import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.tls.ServerFingerprint
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.state.bootstrapLegacyDev
import io.gaelium.wallet.tx.RawTransactionSource
import io.gaelium.wallet.tx.TipHeightSource
import io.gaelium.wallet.tx.TransactionBroadcaster
import io.gaelium.wallet.tx.UtxoSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A scanned address reaches the Send state complete, and goes
 * through the same validation as a typed one. Keys generated on the fly.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScanToSendTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val params = GaeliumMainNetParams.instance
    private lateinit var holder: WalletStateHolder

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        holder = WalletStateHolder(tmp.root, dispatcher)
        holder.bootstrapLegacyDev()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val refusing = object : ConnectionFactory {
        override fun connect(server: ServerFingerprint) = throw java.io.IOException("no network in tests")
    }

    internal fun viewModel() = SendViewModel(
        walletStateHolder = holder,
        electrumClient = ElectrumClient(
            ServerPool(
                listOf(ServerFingerprint("stub", 50002, ByteArray(32)))
            ),
            refusing,
            ioDispatcher = dispatcher,
        ),
        rawTransactionSource = RawTransactionSource { error("no parent in this test") },
        // One old coin of 10 GAEL, so that a valid form can be checked.
        utxoSource = UtxoSource { listOf(Utxo("1".repeat(64), 0, 100, 1_000_000_000L)) },
        tipSource = TipHeightSource { 10_000L },
        broadcaster = TransactionBroadcaster { error("nothing is sent here") },
    )

    @Test
    fun `a scanned 34 character address is in the state in full`() {
        val address = GaeliumKeyGenerator.generate(params).address.toString()
        assertEquals(34, address.length)
        val vm = viewModel()
        vm.onAddressScanned(address)
        assertEquals(address, vm.uiState.value.recipient)
        vm.onAmountChange("1")
        assertEquals(SendUiState.Validation.Ok, vm.uiState.value.validation)
    }

    /** iOS: testAScannedAddressIsValidatedLikeATypedOne. */
    @Test
    fun `a scanned gaelium URI is cleaned and then validated like a typed address`() {
        val address = GaeliumKeyGenerator.generate(params).address.toString()
        val vm = viewModel()
        vm.onAddressScanned("gaelium:$address?amount=1")
        vm.onAmountChange("1")
        assertEquals(address, vm.uiState.value.recipient)
        assertEquals(SendUiState.Validation.Ok, vm.uiState.value.validation)
    }

    /** iOS: testAScannedNonAddressIsRefusedByTheValidation. */
    @Test
    fun `a scanned non-address is still refused by the validation`() {
        val vm = viewModel()
        vm.onAddressScanned("gaelium:not-an-address?amount=1")
        vm.onAmountChange("1")
        assertEquals("not-an-address", vm.uiState.value.recipient)
        assertEquals(
            SendUiState.Validation.Invalid("Recipient is not a valid Gaelium address"),
            vm.uiState.value.validation,
        )
    }

    @Test
    fun `the validation itself does not accept the prefix`() {
        val address = GaeliumKeyGenerator.generate(params).address.toString()
        val vm = viewModel()
        vm.onRecipientChange("gaelium:$address") // typed, not scanned
        vm.onAmountChange("1")
        assertEquals(
            SendUiState.Validation.Invalid("Recipient is not a valid Gaelium address"),
            vm.uiState.value.validation,
        )
    }
}
