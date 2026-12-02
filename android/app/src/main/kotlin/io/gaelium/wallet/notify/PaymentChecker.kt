package io.gaelium.wallet.notify

import io.gaelium.wallet.electrum.TxHistoryEntry
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.util.ScriptHashUtil
import kotlinx.coroutines.CancellationException
import org.bitcoinj.core.Address
import org.bitcoinj.core.LegacyAddress
import org.bitcoinj.core.NetworkParameters
import org.bitcoinj.core.Transaction
import org.bitcoinj.core.TransactionInput
import org.bitcoinj.core.Utils
import org.bitcoinj.script.ScriptBuilder

/** The three Electrum calls a pass needs. */
interface WatchNetwork {
    /** blockchain.scripthash.subscribe: the status, or null if no history. */
    suspend fun status(scripthash: String): String?

    /** blockchain.scripthash.get_history. */
    suspend fun history(scripthash: String): List<TxHistoryEntry>

    /** blockchain.transaction.get, verbose=false: raw hex. */
    suspend fun rawTransaction(txid: String): String
}

/** A payment to show. */
data class ReceivedPayment(
    val txid: String,
    val address: String,
    val accountName: String,
    val amountSats: Long,
    /** Seen in the mempool, not confirmed yet. */
    val pending: Boolean,
    val miningReward: Boolean,
)

fun interface PaymentNotifier {
    fun notify(payment: ReceivedPayment)
}

data class PassReport(
    val notified: Int,
    /** Transactions whose bytes did not hash to their txid. */
    val rejected: Int,
    /** Addresses that could not be checked (network). */
    val failed: Int,
)

/** The bytes received do not hash to the txid asked for, or cannot be read. */
internal class UnverifiedTransaction(detail: String) : Exception(detail)

/**
 * One check of the watched addresses. Works only on what
 * [PaymentWatchStore] holds (public addresses, names, tracking state) and
 * on the network: it has no access to the wallet file or to any key.
 *
 * Per address: the Electrum status first; if it did not change, nothing
 * else is asked. Otherwise the history; each transaction not handled yet
 * is fetched and its txid RECOMPUTED from the bytes received before
 * any amount is read. A transaction that fails this is ignored: nothing is
 * shown, nothing is remembered, and the status is not kept, so the next
 * pass tries again.
 *
 * Not shown: the starting point (the history when the address enters the
 * list), the transactions the app broadcast, and the transactions that
 * spend from the address itself (a send made with the same key elsewhere,
 * and its change).
 */
class PaymentChecker(
    private val store: PaymentWatchStore,
    private val network: WatchNetwork,
    private val notifier: PaymentNotifier,
    private val params: NetworkParameters = GaeliumMainNetParams.instance,
) {
    suspend fun runPass(): PassReport {
        val snapshot = store.snapshot()
        if (!snapshot.enabled) return PassReport(0, 0, 0)
        var notified = 0
        var rejected = 0
        var failed = 0
        for (account in snapshot.accounts) {
            val result = try {
                check(account, snapshot.sent)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed++
                null
            } ?: continue
            rejected += result.rejected
            for (payment in store.commit(result.updated, result.payments)) {
                notifier.notify(payment)
                notified++
            }
        }
        return PassReport(notified, rejected, failed)
    }

    private class AccountResult(
        val updated: WatchedAddress,
        val payments: List<ReceivedPayment>,
        val rejected: Int,
    )

    /** Null if nothing changed for this address since the last pass. */
    private suspend fun check(account: WatchedAddress, sent: List<String>): AccountResult? {
        val address = Address.fromString(params, account.address)
        val scripthash = ScriptHashUtil.addressToScriptHash(account.address, params)
        val status = network.status(scripthash)
        if (!account.needsStart && status == account.status) return null

        val history = network.history(scripthash)
        for (entry in history) {
            if (!PaymentWatchStore.TXID.matches(entry.tx_hash)) throw UnverifiedTransaction("malformed history")
        }
        val maxConfirmed = history.filter { it.height > 0 }.maxOfOrNull { it.height } ?: -1L

        if (account.needsStart) {
            // Starting point: what exists now is old, nothing is shown.
            val mempool = history.filter { it.height <= 0 }.map { SeenTx(it.tx_hash, it.height) }
            return AccountResult(
                updated = account.copy(
                    needsStart = false,
                    status = status,
                    floor = maxOf(account.floor, maxConfirmed),
                    seen = mempool.takeLast(PaymentWatchStore.MAX_SEEN_PER_ADDRESS),
                ),
                payments = emptyList(),
                rejected = 0,
            )
        }

        val heights = history.associate { it.tx_hash to it.height }
        val seen = LinkedHashMap<String, Long>()
        account.seen.forEach { seen[it.txid] = heights[it.txid] ?: it.height }

        val candidates = history.filter { it.tx_hash !in seen && (it.height <= 0 || it.height > account.floor) }
        val ourScript = ScriptBuilder.createOutputScript(address).program
        val ourHash = LegacyAddress.fromBase58(params, account.address).hash
        val payments = ArrayList<ReceivedPayment>()
        var rejected = 0
        var lowestUnresolved = Long.MAX_VALUE
        var complete = true

        for ((i, entry) in candidates.withIndex()) {
            if (i >= MAX_FETCH_PER_ADDRESS) {
                complete = false
                if (entry.height > 0) lowestUnresolved = minOf(lowestUnresolved, entry.height)
                continue
            }
            if (sentByApp(sent, entry.tx_hash)) {
                seen[entry.tx_hash] = entry.height
                continue
            }
            val tx = try {
                verifiedTransaction(entry.tx_hash)
            } catch (_: UnverifiedTransaction) {
                // Ignored: not shown, not remembered, the status is not kept.
                rejected++
                complete = false
                if (entry.height > 0) lowestUnresolved = minOf(lowestUnresolved, entry.height)
                continue
            }
            seen[entry.tx_hash] = entry.height
            val amount = paidTo(tx, ourScript)
            if (amount > 0 && !spendsFrom(tx, ourHash)) {
                payments += ReceivedPayment(
                    txid = entry.tx_hash,
                    address = account.address,
                    accountName = account.name,
                    amountSats = amount,
                    pending = entry.height <= 0,
                    miningReward = tx.isCoinBase,
                )
            }
        }

        // Raise the floor (well below the tip, never past a transaction not handled yet)
        // and forget what lies under it: those transactions are old by height.
        val target = minOf(maxConfirmed - REORG_MARGIN_BLOCKS, lowestUnresolved - 1)
        val floor = maxOf(account.floor, target)
        val kept = seen.entries
            .filter { (_, height) -> height <= 0 || height > floor }
            .map { (txid, height) -> SeenTx(txid, height) }
            .takeLast(PaymentWatchStore.MAX_SEEN_PER_ADDRESS)

        return AccountResult(
            updated = account.copy(status = if (complete) status else account.status, floor = floor, seen = kept),
            payments = payments,
            rejected = rejected,
        )
    }

    /** The transaction for [txid], only if the bytes received hash to [txid]. */
    internal suspend fun verifiedTransaction(txid: String): Transaction {
        val hex = try {
            network.rawTransaction(txid)
        } catch (e: CancellationException) {
            throw e
        } catch (e: io.gaelium.wallet.electrum.ElectrumException.NetworkError) {
            throw e
        } catch (_: Exception) {
            throw UnverifiedTransaction("no bytes for $txid")
        }
        val tx = try {
            Transaction(params, Utils.HEX.decode(hex.trim().lowercase()))
        } catch (_: Exception) {
            throw UnverifiedTransaction("unreadable $txid")
        }
        if (!tx.txId.toString().equals(txid, ignoreCase = true)) {
            throw UnverifiedTransaction("bytes hash to ${tx.txId}, not $txid")
        }
        return tx
    }

    companion object {
        /** Floor kept this many blocks under the highest confirmed transaction. */
        const val REORG_MARGIN_BLOCKS = 100L

        /** At most this many transactions fetched per address and pass; the rest waits. */
        const val MAX_FETCH_PER_ADDRESS = 50

        /** Exact sum, in satoshis, of the outputs that pay [script]. */
        internal fun paidTo(tx: Transaction, script: ByteArray): Long {
            var total = 0L
            for (output in tx.outputs) {
                if (output.scriptBytes.contentEquals(script)) {
                    val value = output.value.value
                    if (value < 0) throw UnverifiedTransaction("negative output")
                    total = Math.addExact(total, value)
                }
            }
            return total
        }

        /** True if an input is signed by the key of the address hashing to [hash160] (P2PKH). */
        internal fun spendsFrom(tx: Transaction, hash160: ByteArray): Boolean =
            !tx.isCoinBase && tx.inputs.any { inputPubKeyHash(it)?.contentEquals(hash160) == true }

        private fun inputPubKeyHash(input: TransactionInput): ByteArray? = try {
            val pubKey = input.scriptSig.chunks.lastOrNull()?.data
            if (pubKey != null && (pubKey.size == 33 || pubKey.size == 65)) Utils.sha256hash160(pubKey) else null
        } catch (_: Exception) {
            null
        }
    }
}
