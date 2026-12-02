package io.gaelium.wallet.notify

import io.gaelium.wallet.electrum.TxHistoryEntry
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.util.ScriptHashUtil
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
import java.security.MessageDigest

/**
 * A scripted Electrum server for the payment watch tests: histories per
 * address, raw transactions per txid, and a status computed like ElectrumX
 * (sha256 of "tx_hash:height:" in order). Counts every call.
 *
 * Keys made here are throwaway test keys that never hold funds.
 */
class WatchTestChain : WatchNetwork {
    val params = GaeliumMainNetParams.instance
    private val histories = HashMap<String, MutableList<TxHistoryEntry>>()
    val raw = HashMap<String, String>()
    var statusCalls = 0
    var historyCalls = 0
    var rawCalls = 0
    var onRawTransaction: (String) -> Unit = {}
    private var seed = 1

    fun newAddress(): Pair<ECKey, String> {
        val key = ECKey()
        return key to Address.fromKey(params, key, Script.ScriptType.P2PKH).toString()
    }

    /** Puts [tx] in the history of each of [addresses] at [height] (<= 0: mempool), and serves its bytes. */
    fun publish(tx: Transaction, height: Long, vararg addresses: String): String {
        val txid = tx.txId.toString()
        raw[txid] = Utils.HEX.encode(tx.bitcoinSerialize())
        for (address in addresses) {
            val list = histories.getOrPut(sh(address)) { mutableListOf() }
            list.removeAll { it.tx_hash == txid }
            list += TxHistoryEntry(txid, height)
        }
        return txid
    }

    /** Moves [txid] to [height] in every history that has it. */
    fun confirm(txid: String, height: Long) {
        for (list in histories.values) {
            val i = list.indexOfFirst { it.tx_hash == txid }
            if (i >= 0) list[i] = TxHistoryEntry(txid, height)
        }
    }

    /** A payment from an outside key to [to]. */
    fun payment(to: String, sats: Long, from: ECKey = ECKey(), extraTo: Pair<String, Long>? = null): Transaction {
        val tx = Transaction(params)
        tx.addInput(spendingInput(tx, from))
        tx.addOutput(Coin.valueOf(sats), Address.fromString(params, to))
        extraTo?.let { (address, value) -> tx.addOutput(Coin.valueOf(value), Address.fromString(params, address)) }
        return tx
    }

    /** A mining reward (coinbase) paying [to]. */
    fun coinbase(to: String, sats: Long): Transaction {
        val tx = Transaction(params)
        tx.addInput(TransactionInput(params, tx, byteArrayOf(3, (seed++).toByte(), 0, 1)))
        tx.addOutput(Coin.valueOf(sats), Address.fromString(params, to))
        return tx
    }

    /** An input signed (shape only) by [key]: scriptSig = <signature> <public key>. */
    fun spendingInput(tx: Transaction, key: ECKey): TransactionInput {
        val scriptSig = ScriptBuilder().data(ByteArray(71) { 0x30 }).data(key.pubKey).build().program
        val outPoint = TransactionOutPoint(params, 0, Sha256Hash.wrap(String.format("%064x", seed++)))
        return TransactionInput(params, tx, scriptSig, outPoint)
    }

    override suspend fun status(scripthash: String): String? {
        statusCalls++
        val list = histories[scripthash].orEmpty()
        if (list.isEmpty()) return null
        val confirmed = list.filter { it.height > 0 }.sortedBy { it.height }
        val mempool = list.filter { it.height <= 0 }
        val text = (confirmed + mempool).joinToString("") { "${it.tx_hash}:${it.height}:" }
        return Utils.HEX.encode(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))
    }

    override suspend fun history(scripthash: String): List<TxHistoryEntry> {
        historyCalls++
        val list = histories[scripthash].orEmpty()
        return list.filter { it.height > 0 }.sortedBy { it.height } + list.filter { it.height <= 0 }
    }

    override suspend fun rawTransaction(txid: String): String {
        rawCalls++
        onRawTransaction(txid)
        return raw[txid] ?: throw IllegalStateException("unknown $txid")
    }

    fun sh(address: String) = ScriptHashUtil.addressToScriptHash(address, params)
}

/** Records what would be shown. */
class RecordingNotifier : PaymentNotifier {
    val shown = mutableListOf<ReceivedPayment>()
    override fun notify(payment: ReceivedPayment) {
        shown += payment
    }
}
