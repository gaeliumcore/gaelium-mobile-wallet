package io.gaelium.wallet.tx

import io.gaelium.wallet.electrum.ElectrumException
import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.network.GaeliumMainNetParams
import org.bitcoinj.core.NetworkParameters
import org.bitcoinj.core.Transaction
import org.bitcoinj.core.Utils

/** Current chain height (blockchain.headers.subscribe). */
fun interface TipHeightSource {
    suspend fun tipHeight(): Long
}

/**
 * The coins of an address, sorted into what can be spent now and what
 * cannot yet.
 */
data class CoinSummary(
    /** Confirmed, and mature if it is a mining reward; or our own unconfirmed change. */
    val spendable: List<Utxo>,
    /** Not confirmed yet (height <= 0) and not our own change. */
    val pending: List<Utxo>,
    /** Mining rewards with fewer than [FeePolicy.COINBASE_MATURITY] confirmations. */
    val maturing: List<Utxo>,
    /**
     * Part of [pending]: our own unconfirmed change held back only because
     * more than [OwnChangeRule.MAX_UNCONFIRMED_ANCESTORS] unconfirmed
     * transactions lie upstream. Spendable after the next block.
     */
    val waitingForBlock: List<Utxo> = emptyList(),
) {
    // Sums of server-announced values: overflow-checked.
    val spendableSats: Long = Amounts.sumOf(spendable) { it.value }
    val pendingSats: Long = Amounts.sumOf(pending) { it.value }
    val maturingSats: Long = Amounts.sumOf(maturing) { it.value }

    /** Everything the address holds: the three categories together. */
    val totalSats: Long = Amounts.add(Amounts.add(spendableSats, pendingSats), maturingSats)
}

/** Remembers parent transactions for the duration of one send preparation. */
class CachingRawTransactionSource(private val source: RawTransactionSource) : RawTransactionSource {
    private val cache = HashMap<String, String>()
    var fetches: Int = 0
        private set

    override suspend fun rawTransactionHex(txid: String): String =
        cache[txid] ?: source.rawTransactionHex(txid).also {
            fetches++
            cache[txid] = it
        }
}

/**
 * Sorts the coins of an address.
 *
 * Confirmations = tip - height + 1. A coin with at least
 * [FeePolicy.COINBASE_MATURITY] confirmations is spendable whether or not it
 * is a mining reward, so its parent is NOT fetched. Only coins of the last
 * 99 blocks can be immature mining rewards: for those, the parent is fetched
 * (once per txid, txid recomputed from the bytes) to see whether it is a
 * coinbase.
 */
class CoinScanner(
    private val utxoSource: UtxoSource,
    private val tipSource: TipHeightSource,
    private val parents: RawTransactionSource,
    private val params: NetworkParameters = GaeliumMainNetParams.instance,
    /** Verified coinbase answers kept across refreshes. */
    private val memory: CoinbaseMemory = CoinbaseMemory.None,
    /** Unconfirmed change of our own sends; null: every unconfirmed coin is Pending. */
    private val ownChange: OwnChangeRule? = null,
) {
    /**
     * @throws InconsistentServerDataException if a recent coin's parent does
     *         not hash to its txid or cannot be read, if a coin is announced
     *         with a value <= 0, or if the totals overflow
     * @throws ElectrumException.NetworkError unchanged on network errors
     */
    suspend fun scan(address: String): CoinSummary {
        val utxos = utxoSource.listUnspent(address)
        val tip = tipSource.tipHeight()
        val spendable = ArrayList<Utxo>()
        val pending = ArrayList<Utxo>()
        val maturing = ArrayList<Utxo>()
        val waiting = ArrayList<Utxo>()
        val isCoinbase = HashMap<String, Boolean>()
        val pass = ownChange?.Pass(parents)
        for (u in utxos) {
            if (u.value <= 0) {
                throw InconsistentServerDataException("non-positive value announced for ${u.tx_hash}:${u.tx_pos}")
            }
            val confirmations = if (u.height <= 0 || u.height > tip) 0L else tip - u.height + 1
            when {
                confirmations < FeePolicy.MIN_CONFIRMATIONS -> when {
                    // Only a coin in the mempool; a height above the tip is a lagging tip.
                    pass == null || u.height > 0 -> pending += u
                    else -> when (pass.judge(u, address)) {
                        OwnChangeRule.Verdict.SPENDABLE -> spendable += u
                        OwnChangeRule.Verdict.CHAIN_TOO_LONG -> {
                            pending += u
                            waiting += u
                        }
                        OwnChangeRule.Verdict.NOT_OURS -> pending += u
                    }
                }
                confirmations >= FeePolicy.COINBASE_MATURITY -> spendable += u
                isCoinbase.getOrPut(u.tx_hash) { coinbaseOf(u.tx_hash) } -> maturing += u
                else -> spendable += u
            }
        }
        return CoinSummary(spendable, pending, maturing, waiting)
    }

    /**
     * From the memory if this txid was already verified; otherwise the
     * parent is fetched and checked, and ONLY a verified answer is
     * remembered (a parent whose bytes do not hash to the txid throws
     * before [CoinbaseMemory.remember] is reached).
     */
    private suspend fun coinbaseOf(txid: String): Boolean =
        memory.isCoinbase(txid) ?: parentIsCoinbase(txid).also { memory.remember(txid, it) }

    private suspend fun parentIsCoinbase(txid: String): Boolean {
        val hex = try {
            parents.rawTransactionHex(txid)
        } catch (e: ElectrumException.NetworkError) {
            throw e
        } catch (e: Exception) {
            throw InconsistentServerDataException("server could not provide parent $txid")
        }
        val tx = try {
            Transaction(params, Utils.HEX.decode(hex.trim()))
        } catch (e: Exception) {
            throw InconsistentServerDataException("parent $txid is unreadable")
        }
        if (!tx.txId.toString().equals(txid, ignoreCase = true)) {
            throw InconsistentServerDataException("parent bytes hash to ${tx.txId}, not $txid")
        }
        return tx.isCoinBase
    }
}

/** Result of choosing coins for a payment. */
sealed interface CoinSelection {
    /** [coins] are the largest spendable coins, just enough for the payment. */
    data class Selected(val coins: List<Utxo>, val estimatedFeeSats: Long) : CoinSelection

    /** Enough funds, but only with more than [FeePolicy.MAX_INPUTS_PER_TX] coins. */
    data class TooManyCoins(val coinsNeeded: Int) : CoinSelection

    data object Insufficient : CoinSelection
}

/** "Max": the largest coins, amount = their sum minus the fee. */
data class MaxSelection(
    val coins: List<Utxo>,
    val amountSats: Long,
    val estimatedFeeSats: Long,
    /** Spendable coins left out because of the per-transaction limit. */
    val remainingCoins: Int,
)

object CoinSelector {

    /**
     * Fee of the builder's model for [inputs] inputs and [outputs] outputs:
     * same size estimate and rate, rounded up, as TransactionBuilder.build.
     */
    fun modelFee(inputs: Int, outputs: Int): Long =
        (TransactionBuilder.estimateSize(inputs, outputs) * TransactionBuilder.DEFAULT_FEE_SATS_PER_KB + 999) / 1000

    /** Largest first; equal values in a stable order (txid, then index). */
    private fun largestFirst(coins: List<Utxo>): List<Utxo> =
        coins.sortedWith(compareByDescending<Utxo> { it.value }.thenBy { it.tx_hash }.thenBy { it.tx_pos })

    /**
     * The fewest largest coins such that total >= amount + fee(n, 2 outputs).
     * That is the condition TransactionBuilder.build requires; it then drops
     * a change below the dust threshold and keeps one output.
     */
    fun selectForAmount(spendable: List<Utxo>, amountSats: Long): CoinSelection {
        val sorted = largestFirst(spendable)
        var total = 0L
        for ((i, coin) in sorted.withIndex()) {
            total = Amounts.add(total, coin.value)
            val n = i + 1
            if (total >= Amounts.add(amountSats, modelFee(n, 2))) {
                return if (n > FeePolicy.MAX_INPUTS_PER_TX) {
                    CoinSelection.TooManyCoins(n)
                } else {
                    CoinSelection.Selected(sorted.subList(0, n).toList(), modelFee(n, 2))
                }
            }
        }
        return CoinSelection.Insufficient
    }

    /**
     * The [FeePolicy.MAX_INPUTS_PER_TX] largest spendable coins, amount =
     * their sum - fee(n, 2). The builder then sees a zero change (below dust)
     * and builds one output; its fee is exactly fee(n, 2). Null if nothing
     * can be sent.
     */
    fun selectMax(spendable: List<Utxo>): MaxSelection? {
        val sorted = largestFirst(spendable)
        val coins = sorted.take(FeePolicy.MAX_INPUTS_PER_TX)
        if (coins.isEmpty()) return null
        val fee = modelFee(coins.size, 2)
        val amount = Amounts.subtract(Amounts.sumOf(coins) { it.value }, fee)
        if (amount < TransactionBuilder.DUST_THRESHOLD_SATS) return null
        return MaxSelection(coins, amount, fee, remainingCoins = sorted.size - coins.size)
    }
}
