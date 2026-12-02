package io.gaelium.wallet.ui.send

import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.electrum.ElectrumException
import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.keys.GaeliumKey
import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.tls.ServerFingerprint
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.state.bootstrapLegacyDev
import io.gaelium.wallet.tx.FeePolicy
import io.gaelium.wallet.tx.RawTransactionSource
import io.gaelium.wallet.tx.TransactionBroadcaster
import io.gaelium.wallet.tx.TransactionBuilder
import io.gaelium.wallet.tx.UtxoParentVerifier
import io.gaelium.wallet.tx.UtxoSource
import io.gaelium.wallet.tx.buildVerifiedTransaction
import io.gaelium.wallet.tx.planVerifiedSend
import io.gaelium.wallet.tx.TipHeightSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.bitcoinj.core.Coin
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.core.Transaction
import org.bitcoinj.core.TransactionInput
import org.bitcoinj.core.TransactionOutPoint
import org.bitcoinj.core.Utils
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The confirmation shows the real fee of the transaction
 * actually built, fees above 1 GAEL are refused, high relative fees are
 * flagged, and Confirm broadcasts exactly the transaction shown.
 * Keys are generated on the fly; the broadcaster is a fake (nothing leaves).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SendFeeTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val params = GaeliumMainNetParams.instance
    private val gael = 100_000_000L
    private val recipient: GaeliumKey = GaeliumKeyGenerator.generate(params)

    private lateinit var holder: WalletStateHolder
    private lateinit var us: GaeliumKey

    private val parents = mutableMapOf<String, String>()
    private var listed: List<Utxo> = emptyList()
    private var utxoCalls = 0
    private var parentFetches = 0
    private val broadcasts = mutableListOf<String>()

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        holder = WalletStateHolder(tmp.root, dispatcher)
        holder.bootstrapLegacyDev()
        val wallet = (holder.state.value as WalletState.Unlocked).wallet
        us = wallet.keyAt(wallet.defaultReceiveIndex)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private var seed = 1

    /** One parent paying us [values]; its coins become the listed coins. */
    private fun coins(vararg values: Long): List<Utxo> {
        val tx = Transaction(params)
        tx.addInput(
            TransactionInput(
                params, tx, ByteArray(0),
                TransactionOutPoint(params, 0, Sha256Hash.wrap(String.format("%064x", seed++))),
            ),
        )
        values.forEach { tx.addOutput(Coin.valueOf(it), us.address) }
        val txid = tx.txId.toString()
        parents[txid] = Utils.HEX.encode(tx.bitcoinSerialize())
        return values.indices.map { Utxo(txid, it, 100, values[it]) }
    }

    private fun noNetworkClient(): ElectrumClient = ElectrumClient(
        ServerPool(
            listOf(ServerFingerprint("stub", 50002, ByteArray(32)))
        ),
        object : ConnectionFactory {
            override fun connect(server: ServerFingerprint) = throw java.io.IOException("no network in tests")
        },
        ioDispatcher = dispatcher,
    )

    private fun viewModel(): SendViewModel = SendViewModel(
        walletStateHolder = holder,
        electrumClient = noNetworkClient(),
        rawTransactionSource = RawTransactionSource { txid ->
            parentFetches++
            parents[txid] ?: throw ElectrumException.ProtocolError(2, "unknown")
        },
        utxoSource = UtxoSource { utxoCalls++; listed },
        tipSource = TipHeightSource { 1_000L }, // coins at height 100: 901 confirmations
        broadcaster = TransactionBroadcaster { hex -> broadcasts += hex; "fake-txid" },
    )

    private fun prepare(vm: SendViewModel, amount: String): SendUiState.Confirmation {
        vm.onRecipientChange(recipient.address.toString())
        vm.onAmountChange(amount)
        assertTrue("form valid", vm.uiState.value.canContinue)
        vm.onContinueClicked()
        return vm.uiState.value.confirmation
    }

    /** Real fee of the builder's model for [inputs] inputs and 2 outputs. */
    private fun modelFee(inputs: Int): Long =
        (TransactionBuilder.estimateSize(inputs, 2) * TransactionBuilder.DEFAULT_FEE_SATS_PER_KB + 999) / 1000

    // ---- 1. the real fee is shown, not the size in bytes ----

    @Test
    fun `the dialog shows the real fee of a three-input transaction, not its size`() {
        listed = coins(50_000_000, 50_000_000, 50_000_000)
        val c = prepare(viewModel(), "1") as SendUiState.Confirmation.Ready
        val plan = c.plan

        assertEquals(3, plan.inputCount)
        assertEquals(522_000L, plan.feeSats)
        assertEquals(modelFee(3), plan.feeSats)
        // Negative assertions: not the size in bytes (the old "226 sats" bug).
        assertNotEquals(TransactionBuilder.estimateSize(3, 2).toLong(), plan.feeSats)
        assertNotEquals(226L, plan.feeSats)
        // The fee is that of the transaction actually built.
        val outputs = plan.transaction.outputs.sumOf { it.value.value }
        assertEquals(150_000_000L - outputs, plan.feeSats)
        assertEquals(1 * gael + 522_000L, plan.totalDebitSats)
        assertEquals(1 * gael, plan.amountSats)
        assertNull("ordinary fee: no warning", c.warning)
        assertTrue(viewModel().uiState.value.confirmation == SendUiState.Confirmation.None)
    }

    // ---- 2. fee above 1 GAEL: refused, no Confirm, no broadcast ----

    @Test
    fun `a fee above one GAEL is refused and nothing can be broadcast`() {
        // Now at most 100 coins are spent, so a fee above 1 GAEL can no
        // longer be built: such a payment is refused earlier, before any
        // construction. The limit itself stays enforced by FeePolicy (see
        // `fee policy thresholds`) and re-checked at Confirm.
        listed = coins(*LongArray(700) { 1_000_000L }) // 700 coins of 0.01 GAEL
        val vm = viewModel()
        val c = prepare(vm, "1")

        assertTrue("refused", c is SendUiState.Confirmation.Refused)
        assertEquals(SendViewModel.TOO_MANY_COINS_MESSAGE, (c as SendUiState.Confirmation.Refused).message)
        assertFalse("no Confirm", vm.uiState.value.canConfirm)

        vm.onConfirmClicked() // direct call anyway
        assertTrue("nothing broadcast", broadcasts.isEmpty())
        assertTrue(modelFee(700) > FeePolicy.MAX_FEE_SATS)
    }

    // ---- 3. fee of 11 % above 0.1 GAEL: warning, Confirm possible ----

    @Test
    fun `a fee of eleven percent above the floor warns and can still be confirmed`() {
        // Now only the coins needed are spent: 0.9 GAEL needs 68 of
        // these 75 coins of 0.0148 GAEL (fee 0.10142 GAEL, 11.27 %).
        listed = coins(*LongArray(75) { 1_480_000L })
        val vm = viewModel()
        val c = prepare(vm, "0.9") as SendUiState.Confirmation.Ready

        assertEquals(68, c.plan.inputCount)
        assertEquals(modelFee(68), c.plan.feeSats)
        assertEquals("High fee: the network fee is 11 % of the amount (68 coins spent).", c.warning)
        assertTrue(vm.uiState.value.canConfirm)

        vm.onConfirmClicked()
        assertEquals(listOf(c.plan.hex), broadcasts)
    }

    // ---- 4. ordinary small sends: no warning ----

    @Test
    fun `ordinary small sends with one to five coins never warn`() {
        for (n in 1..5) {
            parents.clear(); broadcasts.clear()
            listed = coins(*LongArray(n) { 2_000_000L }) // n coins of 0.02 GAEL
            // An amount that needs all n coins (one less would not cover it).
            val amount = n * 2_000_000L - 1_000_000L
            val c = prepare(viewModel(), SendViewModel.satsToPlainGael(amount))
            assertTrue("$n coins: $c", c is SendUiState.Confirmation.Ready)
            assertEquals(n, (c as SendUiState.Confirmation.Ready).plan.inputCount)
            assertNull("$n coins: no warning", c.warning)
        }
    }

    // ---- 5. the limit is far above any honest fee ----

    @Test
    fun `the limit is far above the fee of a hundred-input transaction`() {
        val fee100 = modelFee(100) // computed from the builder's model
        assertTrue("100 inputs: $fee100 sats", fee100 < FeePolicy.MAX_FEE_SATS)
        assertTrue("at least six times above", FeePolicy.MAX_FEE_SATS >= 6 * fee100)
        assertEquals(FeePolicy.Decision.Ok, FeePolicy.evaluate(fee100, 100 * gael))
    }

    @Test
    fun `fee policy thresholds`() {
        assertEquals(FeePolicy.Decision.Refused, FeePolicy.evaluate(FeePolicy.MAX_FEE_SATS + 1, 1_000 * gael))
        assertEquals(FeePolicy.Decision.Ok, FeePolicy.evaluate(FeePolicy.MAX_FEE_SATS, 1_000 * gael))
        // Over 10 % but under the 0.1 GAEL floor: no warning.
        assertEquals(FeePolicy.Decision.Ok, FeePolicy.evaluate(FeePolicy.WARN_FEE_FLOOR_SATS, gael / 100))
        // Over the floor but under 10 %: no warning.
        assertEquals(FeePolicy.Decision.Ok, FeePolicy.evaluate(20_000_000L, 10 * gael))
        // Both: warning.
        assertEquals(FeePolicy.Decision.Warn(20), FeePolicy.evaluate(20_000_000L, 1 * gael))
    }

    // ---- 6. what is broadcast is what was shown ----

    @Test
    fun `confirm broadcasts the transaction shown even if the coins change meanwhile`() {
        listed = coins(50_000_000, 50_000_000, 50_000_000)
        val vm = viewModel()
        val shown = (prepare(vm, "1") as SendUiState.Confirmation.Ready).plan

        // The server now lists other coins.
        listed = coins(5 * gael)
        val callsBeforeConfirm = utxoCalls // display scan + preparation scan
        vm.onConfirmClicked()

        assertEquals("coin list not queried again at Confirm", callsBeforeConfirm, utxoCalls)
        assertEquals("byte for byte", listOf(shown.hex), broadcasts)
        assertEquals(SendUiState.BroadcastState.Success("fake-txid"), vm.uiState.value.broadcastState)
    }

    @Test
    fun `the plan is byte-identical to the parent-verified build`() {
        listed = coins(50_000_000, 30_000_000)
        val verifier = UtxoParentVerifier(RawTransactionSource { parents.getValue(it) }, params)
        val wallet = (holder.state.value as WalletState.Unlocked).wallet
        val plan = runBlocking {
            planVerifiedSend(listed, us, wallet, recipient.address, gael / 2, verifier, TransactionBuilder(params))
        }
        val m6 = runBlocking {
            buildVerifiedTransaction(listed, us, listOf(recipient.address to gael / 2), verifier, TransactionBuilder(params))
        }
        assertEquals(Utils.HEX.encode(m6.bitcoinSerialize()), plan.hex)
    }

    // ---- failures: explained, no numbers, no Confirm ----

    @Test
    fun `insufficient funds is explained without Confirm`() {
        listed = coins(10_000_000)
        val vm = viewModel()
        val c = prepare(vm, "0.1") // all of it: nothing left for the fee
        assertEquals(SendUiState.Confirmation.Refused(SendViewModel.INSUFFICIENT_FUNDS_MESSAGE), c)
        vm.onConfirmClicked()
        assertTrue(broadcasts.isEmpty())
    }

    @Test
    fun `inconsistent server data is explained without Confirm`() {
        listed = coins(5 * gael).map { it.copy(tx_pos = 9) } // output absent from the parent
        val vm = viewModel()
        assertEquals(
            SendUiState.Confirmation.Refused("The server returned inconsistent data. Nothing was sent. Try again later."),
            prepare(vm, "1"),
        )
        vm.onConfirmClicked()
        assertTrue(broadcasts.isEmpty())
    }

    @Test
    fun `a lock during preparation leaves nothing to confirm`() {
        listed = coins(5 * gael)
        val vm = viewModel()
        prepare(vm, "1")
        holder.lock()
        assertEquals(SendUiState.Confirmation.None, vm.uiState.value.confirmation)
        vm.onConfirmClicked()
        assertTrue(broadcasts.isEmpty())
    }

}
