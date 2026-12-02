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
 * The amount field keeps what was typed, "1,5" is 1.5 GAEL
 * (never 15), and each refusal says why. Keys generated on the fly.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SendAmountFieldTest {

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

    private val recipient = GaeliumKeyGenerator.generate(params).address.toString()

    @Test
    fun `1,5 stays 1,5 in the field and is read as 1_5 GAEL, never 15`() {
        val vm = viewModel()
        vm.onRecipientChange(recipient)
        vm.onAmountChange("1,5")
        assertEquals("1,5", vm.uiState.value.amountText)
        assertEquals(SendUiState.Validation.Ok, vm.uiState.value.validation)
        assertEquals(150_000_000L, SendViewModel.gaelToSats(vm.uiState.value.amountText))
    }

    @Test
    fun `a refused amount is kept as typed and says why`() {
        val vm = viewModel()
        vm.onRecipientChange(recipient)
        val cases = mapOf(
            "1,000.5" to "Use a single decimal separator, either . or ,",
            "1 000" to "Remove the spaces: thousands separators are not accepted",
            "0.123456789" to "At most 8 decimal places",
            "1,,5" to "Use a single decimal separator, either . or ,",
        )
        for ((text, message) in cases) {
            vm.onAmountChange(text)
            assertEquals(text, vm.uiState.value.amountText)
            assertEquals(text, SendUiState.Validation.Invalid(message), vm.uiState.value.validation)
            assertEquals(false, vm.uiState.value.canContinue)
        }
    }
}
