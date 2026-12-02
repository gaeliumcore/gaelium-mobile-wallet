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
import io.gaelium.wallet.tx.CoinScanner
import io.gaelium.wallet.tx.CoinSelection
import io.gaelium.wallet.tx.CoinSelector
import io.gaelium.wallet.tx.FeePolicy
import io.gaelium.wallet.tx.RawTransactionSource
import io.gaelium.wallet.tx.SpendableUtxo
import io.gaelium.wallet.tx.TipHeightSource
import io.gaelium.wallet.tx.TransactionBroadcaster
import io.gaelium.wallet.tx.TransactionBuilder
import io.gaelium.wallet.tx.UtxoSource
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Only the coins needed (largest first), only confirmed and mature
 * coins, at most 100 per transaction, and Max. Keys generated on the fly,
 * fake server and fake broadcaster: nothing leaves the machine.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CoinSelectionTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val params = GaeliumMainNetParams.instance
    private val gael = 100_000_000L
    private val tip = 10_000L
    private val recipient: GaeliumKey = GaeliumKeyGenerator.generate(params)

    private lateinit var holder: WalletStateHolder
    private lateinit var us: GaeliumKey

    private val parents = mutableMapOf<String, String>()
    private val fetched = mutableListOf<String>()
    private var listed: List<Utxo> = emptyList()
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

    /** One parent paying us [values] at [height]; returns its coins. */
    private fun coins(vararg values: Long, height: Long = 100, coinbase: Boolean = false): List<Utxo> {
        val tx = Transaction(params)
        val input = if (coinbase) {
            TransactionInput(
                params, tx, byteArrayOf(0x02, seed++.toByte(), 0x01),
                TransactionOutPoint(params, 0xFFFFFFFFL, Sha256Hash.ZERO_HASH),
            )
        } else {
            TransactionInput(
                params, tx, ByteArray(0),
                TransactionOutPoint(params, 0, Sha256Hash.wrap(String.format("%064x", seed++))),
            )
        }
        tx.addInput(input)
        values.forEach { tx.addOutput(Coin.valueOf(it), us.address) }
        assertEquals(coinbase, tx.isCoinBase)
        val txid = tx.txId.toString()
        parents[txid] = Utils.HEX.encode(tx.bitcoinSerialize())
        return values.indices.map { Utxo(txid, it, height, values[it]) }
    }

    private val rawSource = RawTransactionSource { txid ->
        fetched += txid
        parents[txid] ?: throw ElectrumException.ProtocolError(2, "unknown")
    }

    private fun scanner() = CoinScanner(UtxoSource { listed }, TipHeightSource { tip }, rawSource, params)

    private fun noNetworkClient(): ElectrumClient = ElectrumClient(
        ServerPool(
            listOf(ServerFingerprint("stub", 50002, ByteArray(32)))
        ),
        object : ConnectionFactory {
            override fun connect(server: ServerFingerprint) = throw java.io.IOException("no network in tests")
        },
        ioDispatcher = dispatcher,
    )

    private fun viewModel() = SendViewModel(
        walletStateHolder = holder,
        electrumClient = noNetworkClient(),
        rawTransactionSource = rawSource,
        utxoSource = UtxoSource { listed },
        tipSource = TipHeightSource { tip },
        broadcaster = TransactionBroadcaster { hex -> broadcasts += hex; "fake-txid" },
    )

    private fun prepare(vm: SendViewModel, amount: String): SendUiState.Confirmation {
        vm.onRecipientChange(recipient.address.toString())
        vm.onAmountChange(amount)
        assertTrue("form valid: ${vm.uiState.value.validation}", vm.uiState.value.canContinue)
        vm.onContinueClicked()
        return vm.uiState.value.confirmation
    }

    private fun ready(c: SendUiState.Confirmation) = c as SendUiState.Confirmation.Ready

    // ---- 1. largest first, minimum needed ----

    @Test
    fun `the largest coins are chosen, and only as many as needed`() {
        listed = coins(1 * gael, 5 * gael, 2 * gael, 3 * gael, 4 * gael)
        val sel = CoinSelector.selectForAmount(listed, 8 * gael) as CoinSelection.Selected
        assertEquals(listOf(5 * gael, 4 * gael), sel.coins.map { it.value }) // 9 GAEL >= 8 + fee

        val plan = ready(prepare(viewModel(), "8")).plan
        assertEquals(2, plan.inputCount)
        val spent = plan.transaction.inputs.map { it.outpoint.index.toInt() }.toSet()
        assertEquals("outputs 1 (5 GAEL) and 4 (4 GAEL)", setOf(1, 4), spent)
        // The selection's fee model matches the real fee of the transaction built.
        assertEquals(sel.estimatedFeeSats, plan.feeSats)
    }

    // ---- 2. unconfirmed coins ----

    @Test
    fun `unconfirmed coins are never chosen and are shown as Pending`() {
        listed = coins(50 * gael, height = 0) + coins(1 * gael)
        val summary = runBlocking { scanner().scan(us.address.toString()) }
        assertEquals(50 * gael, summary.pendingSats)
        assertEquals(1 * gael, summary.spendableSats)

        val vm = viewModel()
        assertEquals(50 * gael, vm.uiState.value.pendingSats)
        assertEquals(1 * gael, vm.uiState.value.availableSats)
        val plan = ready(prepare(vm, "0.5")).plan
        assertEquals(1, plan.inputCount) // only the confirmed 1 GAEL coin
    }

    // ---- 3. coinbase maturity ----

    @Test
    fun `a mining reward with 99 confirmations is Maturing, with 100 it is spendable`() {
        val c99 = coins(10 * gael, height = tip - 99 + 1, coinbase = true) // 99 confirmations
        val c100 = coins(7 * gael, height = tip - 100 + 1, coinbase = true) // 100 confirmations
        listed = c99 + c100
        val summary = runBlocking { scanner().scan(us.address.toString()) }
        assertEquals(listOf(10 * gael), summary.maturing.map { it.value })
        assertEquals(listOf(7 * gael), summary.spendable.map { it.value })

        val vm = viewModel()
        assertEquals(10 * gael, vm.uiState.value.maturingSats)
        val plan = ready(prepare(vm, "6")).plan
        assertEquals(c100.single().tx_hash, plan.transaction.inputs.single().outpoint.hash.toString())
    }

    @Test
    fun `a recent coin that is not a mining reward is spendable`() {
        listed = coins(3 * gael, height = tip - 10)
        val summary = runBlocking { scanner().scan(us.address.toString()) }
        assertEquals(3 * gael, summary.spendableSats)
        assertEquals(1, fetched.size) // recent: its parent was checked once
    }

    // ---- 4. old coins: no parent fetched for display ----

    @Test
    fun `old coins are spendable without fetching any parent for display`() {
        listed = coins(2 * gael, 3 * gael, height = tip - 100) + coins(1 * gael, height = 1)
        val vm = viewModel()
        assertEquals(6 * gael, vm.uiState.value.availableSats)
        assertTrue("no parent fetched: $fetched", fetched.isEmpty())
    }

    // ---- 5. more than 100 coins needed: refused before anything ----

    @Test
    fun `a payment that would need 101 coins is refused before any verification`() {
        listed = coins(*LongArray(150) { 1 * gael })
        // 100 coins = 100 GAEL; 100 GAEL - 0.14878 is fine, 100 GAEL is not.
        val vm = viewModel()
        val c = prepare(vm, "100")
        assertEquals(SendUiState.Confirmation.Refused(SendViewModel.TOO_MANY_COINS_MESSAGE), c)
        assertTrue("no parent fetched, nothing verified", fetched.isEmpty())
        vm.onConfirmClicked()
        assertTrue(broadcasts.isEmpty())
        assertTrue(CoinSelector.selectForAmount(listed, 100 * gael) is CoinSelection.TooManyCoins)
    }

    // ---- 6. Max with 250 coins ----

    @Test
    fun `Max with 250 coins spends exactly the 100 largest and says some remain`() {
        listed = coins(*LongArray(250) { (it + 1) * 1_000_000L }) // 0.01 .. 2.5 GAEL
        val vm = viewModel()
        vm.onRecipientChange(recipient.address.toString())
        vm.onMaxClicked()

        val largest100 = listed.sortedByDescending { it.value }.take(100)
        val expectedAmount = largest100.sumOf { it.value } - CoinSelector.modelFee(100, 2)
        assertEquals(SendViewModel.satsToPlainGael(expectedAmount), vm.uiState.value.amountText)
        assertEquals(SendViewModel.maxRemainingMessage(150), vm.uiState.value.maxInfo)

        vm.onContinueClicked()
        val plan = ready(vm.uiState.value.confirmation).plan
        assertEquals(100, plan.inputCount)
        assertEquals(largest100.map { it.tx_pos }.toSet(), plan.transaction.inputs.map { it.outpoint.index.toInt() }.toSet())
        assertEquals(expectedAmount, plan.amountSats)
        assertEquals("one output: everything goes to the recipient", 1, plan.transaction.outputs.size)
        assertEquals(CoinSelector.modelFee(100, 2), plan.feeSats)
        assertTrue(plan.feeSats < FeePolicy.MAX_FEE_SATS)
    }

    @Test
    fun `Max with fewer than 100 coins says nothing remains`() {
        listed = coins(1 * gael, 2 * gael)
        val vm = viewModel()
        vm.onMaxClicked()
        assertNull(vm.uiState.value.maxInfo)
        assertEquals(SendViewModel.satsToPlainGael(3 * gael - CoinSelector.modelFee(2, 2)), vm.uiState.value.amountText)
    }

    // ---- 7. verified value differs from the announced one ----

    @Test
    fun `a chosen coin whose verified value differs from the announced one is refused`() {
        val honest = coins(5 * gael)
        listed = honest.map { it.copy(value = 8 * gael) } // server announces 8, parent says 5
        val vm = viewModel()
        val c = prepare(vm, "6")
        assertEquals(
            SendUiState.Confirmation.Refused("The server returned inconsistent data. Nothing was sent. Try again later."),
            c,
        )
        vm.onConfirmClicked()
        assertTrue(broadcasts.isEmpty())
    }

    // ---- 8. non-regression ----

    @Test
    fun `with a single honest coin the transaction is byte-identical to the one before coin selection`() {
        listed = coins(5 * gael)
        val plan = ready(prepare(viewModel(), "1.5")).plan
        val before = TransactionBuilder(params).build(
            inputs = listed.map { SpendableUtxo(it.tx_hash, it.tx_pos, it.value, us) },
            destinations = listOf(recipient.address to 150_000_000L),
            changeAddress = us.address,
        )
        assertEquals(Utils.HEX.encode(before.bitcoinSerialize()), plan.hex)
    }

    // ---- 9. 100 coins: under the limit, no warning ----

    @Test
    fun `a 100-coin payment stays under the fee limit without warning`() {
        listed = coins(*LongArray(100) { 1 * gael })
        val c = ready(prepare(viewModel(), "99.5"))
        assertEquals(100, c.plan.inputCount)
        assertEquals(CoinSelector.modelFee(100, 2), c.plan.feeSats)
        assertTrue(c.plan.feeSats < FeePolicy.MAX_FEE_SATS)
        assertNull(c.warning)
    }
}
