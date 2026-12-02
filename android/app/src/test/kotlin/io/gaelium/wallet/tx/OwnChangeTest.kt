package io.gaelium.wallet.tx

import io.gaelium.wallet.electrum.ElectrumException
import io.gaelium.wallet.electrum.TxHistoryEntry
import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.network.GaeliumMainNetParams
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.bitcoinj.core.Address
import org.bitcoinj.core.Coin
import org.bitcoinj.core.ECKey
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.core.Transaction
import org.bitcoinj.core.TransactionInput
import org.bitcoinj.core.TransactionOutPoint
import org.bitcoinj.core.Utils
import org.bitcoinj.script.Script
import org.bitcoinj.script.ScriptBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Own unconfirmed change. Seen on a phone: 10 GAEL, a send of 2, the 7.9977 GAEL of
 * change stayed Pending until the next block. Now the unconfirmed change
 * of our own sends is Available to send; an unconfirmed incoming payment
 * stays Pending. Throwaway keys made here, never holding funds; the
 * scriptSigs have the P2PKH shape (signature, public key) only.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnChangeTest {

    private val params = GaeliumMainNetParams.instance
    private val tip = 1_000L

    private fun newAddress(): Pair<ECKey, String> {
        val key = ECKey()
        return key to Address.fromKey(params, key, Script.ScriptType.P2PKH).toString()
    }

    private val active = newAddress()
    private val otherAccount = newAddress()
    private val stranger = newAddress()

    private val raw = HashMap<String, String>()
    private val histories = HashMap<String, MutableList<TxHistoryEntry>>()
    private val unspent = HashMap<String, MutableList<Utxo>>()
    private var seed = 1

    /** Serves [tx], puts it in the history of [addresses] at [height]. */
    private fun publish(tx: Transaction, height: Long, vararg addresses: String): String {
        val txid = tx.txId.toString()
        raw[txid] = Utils.HEX.encode(tx.bitcoinSerialize())
        addresses.forEach { histories.getOrPut(it) { mutableListOf() } += TxHistoryEntry(txid, height) }
        return txid
    }

    private fun input(tx: Transaction, key: ECKey, prevTxid: String, index: Long): TransactionInput {
        val scriptSig = ScriptBuilder().data(ByteArray(71) { 0x30 }).data(key.pubKey).build().program
        return TransactionInput(params, tx, scriptSig, TransactionOutPoint(params, index, Sha256Hash.wrap(prevTxid)))
    }

    /** A confirmed transaction from a stranger paying [to]: returns its txid (output 0). */
    private fun confirmedFunding(to: String, sats: Long, height: Long = 500): String {
        val tx = Transaction(params)
        tx.addInput(input(tx, stranger.first, String.format("%064x", seed++), 0))
        tx.addOutput(Coin.valueOf(sats), Address.fromString(params, to))
        return publish(tx, height, to)
    }

    /**
     * A send signed by [signers] (each spending its outpoint), paying 2 GAEL
     * outside and [change] back to the active account, in the mempool.
     */
    private fun send(change: Long, vararg spends: Triple<ECKey, String, String>, height: Long = 0): String {
        val tx = Transaction(params)
        spends.forEach { (key, _, outpoint) -> tx.addInput(input(tx, key, outpoint, 0)) }
        tx.addOutput(Coin.valueOf(200_000_000), Address.fromString(params, newAddress().second))
        tx.addOutput(Coin.valueOf(change), Address.fromString(params, active.second))
        val addresses = (spends.map { it.second } + active.second).distinct().toTypedArray()
        return publish(tx, height, *addresses)
    }

    private fun listUnspent(address: String, txid: String, pos: Int, value: Long, height: Long) {
        unspent.getOrPut(address) { mutableListOf() } += Utxo(txid, pos, height, value)
    }

    private val rawSource = RawTransactionSource { txid ->
        raw[txid] ?: throw ElectrumException.ProtocolError(2, "unknown")
    }

    private fun scanner(rule: Boolean = true) = CoinScanner(
        UtxoSource { unspent[it].orEmpty() },
        TipHeightSource { tip },
        rawSource,
        params,
        ownChange = if (rule) {
            OwnChangeRule(
                WalletAddressSource { listOf(active.second, otherAccount.second) },
                HistorySource { histories[it].orEmpty() },
                params,
            )
        } else {
            null
        },
    )

    private fun scan(rule: Boolean = true) = runBlocking { scanner(rule).scan(active.second) }

    /** A chain of [length] unconfirmed sends from the active account, each spending the previous change. */
    private fun ownChain(length: Int): String {
        var prev = confirmedFunding(active.second, 1_000 * 100_000_000L)
        var change = 900 * 100_000_000L
        repeat(length) {
            change -= 300_000_000
            prev = send(change, Triple(active.first, active.second, prev))
        }
        listUnspent(active.second, prev, 1, change, 0)
        return prev
    }

    @Test
    fun `the change of our own send is available at once`() {
        val funding = confirmedFunding(active.second, 1_000_000_000)
        val sent = send(799_770_000, Triple(active.first, active.second, funding))
        listUnspent(active.second, sent, 1, 799_770_000, 0)

        val summary = scan()
        assertEquals(799_770_000L, summary.spendableSats)
        assertEquals(0L, summary.pendingSats)
        // Without the rule: the same coin was Pending.
        assertEquals(799_770_000L, scan(rule = false).pendingSats)
    }

    @Test
    fun `an input signed by another account of this wallet counts as ours`() {
        val funding = confirmedFunding(otherAccount.second, 1_000_000_000)
        val sent = send(500_000_000, Triple(otherAccount.first, otherAccount.second, funding))
        listUnspent(active.second, sent, 1, 500_000_000, 0)
        assertEquals(500_000_000L, scan().spendableSats)
    }

    @Test
    fun `an unconfirmed payment from a third party stays pending`() {
        val funding = confirmedFunding(stranger.second, 1_000_000_000)
        val payment = send(300_000_000, Triple(stranger.first, stranger.second, funding))
        listUnspent(active.second, payment, 1, 300_000_000, 0)
        val summary = scan()
        assertEquals(0L, summary.spendableSats)
        assertEquals(300_000_000L, summary.pendingSats)
    }

    @Test
    fun `a parent with one foreign input stays pending`() {
        val ours = confirmedFunding(active.second, 1_000_000_000)
        val theirs = confirmedFunding(stranger.second, 1_000_000_000)
        val mixed = send(
            1_500_000_000,
            Triple(active.first, active.second, ours),
            Triple(stranger.first, stranger.second, theirs),
        )
        listUnspent(active.second, mixed, 1, 1_500_000_000, 0)
        val summary = scan()
        assertEquals(0L, summary.spendableSats)
        assertEquals(1_500_000_000L, summary.pendingSats)
    }

    @Test
    fun `our send of an unconfirmed incoming payment stays pending`() {
        // Upstream, a third party's unconfirmed payment: it could still vanish.
        val strangerFunding = confirmedFunding(stranger.second, 1_000_000_000)
        val incoming = send(800_000_000, Triple(stranger.first, stranger.second, strangerFunding))
        val ourSend = send(500_000_000, Triple(active.first, active.second, incoming))
        listUnspent(active.second, ourSend, 1, 500_000_000, 0)
        assertEquals(0L, scan().spendableSats)
    }

    @Test
    fun `a chain of 10 unconfirmed transactions is accepted`() {
        ownChain(10)
        val summary = scan()
        assertEquals(1, summary.spendable.size)
        assertTrue(summary.waitingForBlock.isEmpty())
    }

    @Test
    fun `a chain of 11 unconfirmed transactions stays pending and waits for a block`() {
        ownChain(11)
        val summary = scan()
        assertTrue(summary.spendable.isEmpty())
        assertEquals(1, summary.pending.size)
        assertEquals(summary.pending, summary.waitingForBlock)
    }

    @Test
    fun `bytes that do not hash to the txid keep the coin pending`() {
        val funding = confirmedFunding(active.second, 1_000_000_000)
        val sent = send(799_770_000, Triple(active.first, active.second, funding))
        listUnspent(active.second, sent, 1, 799_770_000, 0)
        raw[sent] = raw[funding]!! // another transaction's bytes
        assertEquals(0L, scan().spendableSats)
        assertEquals(799_770_000L, scan().pendingSats)
    }

    @Test
    fun `a coin at an index that does not pay the active account stays pending`() {
        val funding = confirmedFunding(active.second, 1_000_000_000)
        val sent = send(799_770_000, Triple(active.first, active.second, funding))
        // Index 0 pays the outside recipient, not us.
        listUnspent(active.second, sent, 0, 200_000_000, 0)
        assertEquals(0L, scan().spendableSats)
    }

    // ---- Send screen ----

    private fun sendViewModel(dispatcher: kotlinx.coroutines.test.TestDispatcher, dir: java.io.File): io.gaelium.wallet.ui.send.SendViewModel {
        val holder = io.gaelium.wallet.state.WalletStateHolder(dir, dispatcher)
        val wallet = io.gaelium.wallet.wallet.Wallet.fromSnapshot(
            io.gaelium.wallet.wallet.WalletSnapshot(
                version = io.gaelium.wallet.wallet.Wallet.SCHEMA_VERSION,
                name = "Test",
                createdAt = 0L,
                wifs = listOf(active.first.getPrivateKeyAsWiF(params), otherAccount.first.getPrivateKeyAsWiF(params)),
                defaultReceiveIndex = 0,
                defaultChangeIndex = 0,
            ),
            params,
        )
        holder.forceState(io.gaelium.wallet.state.WalletState.Unlocked(wallet = wallet, logicalName = "Test"))
        val client = io.gaelium.wallet.electrum.ElectrumClient(
            io.gaelium.wallet.network.pool.ServerPool(
                listOf(io.gaelium.wallet.network.tls.ServerFingerprint("stub", 50002, ByteArray(32))),
            ),
            object : io.gaelium.wallet.electrum.ConnectionFactory {
                override fun connect(server: io.gaelium.wallet.network.tls.ServerFingerprint) =
                    throw java.io.IOException("no network in tests")
            },
            ioDispatcher = dispatcher,
        )
        return io.gaelium.wallet.ui.send.SendViewModel(
            walletStateHolder = holder,
            electrumClient = client,
            rawTransactionSource = rawSource,
            utxoSource = UtxoSource { unspent[it].orEmpty() },
            tipSource = TipHeightSource { tip },
            broadcaster = TransactionBroadcaster { "unused" },
            ownChange = OwnChangeRule(
                WalletAddressSource { wallet.allAddresses() },
                HistorySource { histories[it].orEmpty() },
                params,
            ),
        )
    }

    private fun <T> withMain(block: (kotlinx.coroutines.test.TestDispatcher, java.io.File) -> T): T {
        val dispatcher = kotlinx.coroutines.test.UnconfinedTestDispatcher()
        kotlinx.coroutines.Dispatchers.setMain(dispatcher)
        val dir = kotlin.io.path.createTempDirectory("ownchange").toFile()
        return try {
            block(dispatcher, dir)
        } finally {
            kotlinx.coroutines.Dispatchers.resetMain()
            dir.deleteRecursively()
        }
    }

    private fun prepare(vm: io.gaelium.wallet.ui.send.SendViewModel, amount: String) = vm.run {
        onRecipientChange(newAddress().second)
        onAmountChange(amount)
        onContinueClicked()
        uiState.value.confirmation
    }

    @Test
    fun `the send screen spends our unconfirmed change, Max included`() = withMain { dispatcher, dir ->
        val funding = confirmedFunding(active.second, 1_000_000_000)
        val sent = send(799_770_000, Triple(active.first, active.second, funding))
        listUnspent(active.second, sent, 1, 799_770_000, 0)
        val vm = sendViewModel(dispatcher, dir)
        assertEquals(799_770_000L, vm.uiState.value.availableSats)
        assertEquals(0L, vm.uiState.value.pendingSats)

        val ready = prepare(vm, "5") as io.gaelium.wallet.ui.send.SendUiState.Confirmation.Ready
        assertEquals(sent, ready.plan.transaction.inputs.single().outpoint.hash.toString())

        vm.onConfirmDismissed()
        vm.onMaxClicked()
        val max = vm.uiState.value.amountText
        assertTrue("Max includes the change: $max", max.toBigDecimal() > java.math.BigDecimal("7.99"))
    }

    @Test
    fun `a payment that needs coins held by the chain limit says to wait for a block`() = withMain { dispatcher, dir ->
        ownChain(11)
        val vm = sendViewModel(dispatcher, dir)
        assertEquals(0L, vm.uiState.value.availableSats)
        vm.onRecipientChange(newAddress().second)
        vm.onAmountChange("1")
        assertEquals(
            io.gaelium.wallet.ui.send.SendUiState.Validation.Invalid("Waiting for the next block. Try again in a few minutes."),
            vm.uiState.value.validation,
        )
        // More than the held-back change: the usual message.
        vm.onAmountChange("100000")
        assertEquals(
            io.gaelium.wallet.ui.send.SendUiState.Validation.Invalid("Amount exceeds available balance"),
            vm.uiState.value.validation,
        )
    }

    @Test
    fun `mining rewards keep the 100 confirmations rule`() {
        val tx = Transaction(params)
        tx.addInput(
            TransactionInput(
                params, tx, byteArrayOf(0x02, 0x01, 0x01),
                TransactionOutPoint(params, 0xFFFFFFFFL, Sha256Hash.ZERO_HASH),
            ),
        )
        tx.addOutput(Coin.valueOf(5_000_000_000), Address.fromString(params, active.second))
        val txid = publish(tx, tip - 50, active.second)
        listUnspent(active.second, txid, 0, 5_000_000_000, tip - 50)
        val summary = scan()
        assertEquals(5_000_000_000L, summary.maturingSats)
        assertEquals(0L, summary.spendableSats)
    }
}
