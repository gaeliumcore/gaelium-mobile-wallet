package io.gaelium.wallet.tx

import io.gaelium.wallet.electrum.ElectrumException
import io.gaelium.wallet.electrum.TxHistoryEntry
import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.network.GaeliumMainNetParams
import org.bitcoinj.core.LegacyAddress
import org.bitcoinj.core.NetworkParameters
import org.bitcoinj.core.Transaction
import org.bitcoinj.core.TransactionInput
import org.bitcoinj.core.Utils
import org.bitcoinj.script.ScriptBuilder

/** History of an address (blockchain.scripthash.get_history): height <= 0 is the mempool. */
fun interface HistorySource {
    suspend fun history(address: String): List<TxHistoryEntry>
}

/** The public addresses of every account of the open wallet. */
fun interface WalletAddressSource {
    fun addresses(): Collection<String>
}

/**
 * Unconfirmed change of our own sends, as Bitcoin Core
 * does by default (-spendzeroconfchange=1): it spends the unconfirmed
 * change of its own transactions, never an unconfirmed incoming payment.
 *
 * An unconfirmed coin is spendable only if:
 * - its parent transaction, fetched and checked (txid recomputed from the
 *   bytes), pays the coin's address at the coin's index;
 * - EVERY input of the parent carries, in its P2PKH scriptSig, the public
 *   key of an address of THIS wallet (any account), read from the
 *   transaction itself;
 * - the same holds for every unconfirmed transaction upstream, and there
 *   are at most [MAX_UNCONFIRMED_ANCESTORS] of them, the parent included.
 *
 * Whether an upstream transaction is still unconfirmed is read from the
 * history of the wallet address that signed the input spending it. A
 * transaction that is absent from that history, a coinbase, an input that
 * is not P2PKH, or bytes that do not check out: the coin stays Pending.
 */
class OwnChangeRule(
    private val walletAddresses: WalletAddressSource,
    private val history: HistorySource,
    private val params: NetworkParameters = GaeliumMainNetParams.instance,
) {
    enum class Verdict {
        /** Our own change: Available to send. */
        SPENDABLE,

        /** Our own change, but more than [MAX_UNCONFIRMED_ANCESTORS] unconfirmed transactions upstream. */
        CHAIN_TOO_LONG,

        /** An incoming payment or anything that cannot be shown to be ours: Pending. */
        NOT_OURS,
    }

    /** One judgement pass: transactions and histories fetched once each. */
    inner class Pass(private val parents: RawTransactionSource) {
        /** hash160 (hex) -> address, for every account of the wallet. */
        private val ours: Map<String, String> = walletAddresses.addresses().associateBy { address ->
            Utils.HEX.encode(LegacyAddress.fromBase58(params, address).hash)
        }
        private val heights = HashMap<String, Map<String, Long>>()
        private val transactions = HashMap<String, Transaction?>()
        private val verdicts = HashMap<String, Verdict>()

        /**
         * @throws ElectrumException.NetworkError unchanged
         */
        suspend fun judge(coin: Utxo, coinAddress: String): Verdict {
            val parent = verified(coin.tx_hash) ?: return Verdict.NOT_OURS
            if (coin.tx_pos < 0 || coin.tx_pos >= parent.outputs.size) return Verdict.NOT_OURS
            val coinScript = ScriptBuilder.createOutputScript(LegacyAddress.fromBase58(params, coinAddress)).program
            if (!parent.getOutput(coin.tx_pos.toLong()).scriptBytes.contentEquals(coinScript)) return Verdict.NOT_OURS
            return verdicts.getOrPut(coin.tx_hash) { upstream(coin.tx_hash) }
        }

        private suspend fun upstream(start: String): Verdict {
            val visited = LinkedHashSet<String>()
            val queue = ArrayDeque(listOf(start))
            while (queue.isNotEmpty()) {
                val txid = queue.removeFirst()
                if (!visited.add(txid)) continue
                if (visited.size > MAX_UNCONFIRMED_ANCESTORS) return Verdict.CHAIN_TOO_LONG
                val tx = verified(txid) ?: return Verdict.NOT_OURS
                if (tx.isCoinBase) return Verdict.NOT_OURS
                for (input in tx.inputs) {
                    val signer = signerHash160(input)?.let { ours[Utils.HEX.encode(it)] } ?: return Verdict.NOT_OURS
                    val prev = input.outpoint.hash.toString()
                    val height = heightsOf(signer)[prev] ?: return Verdict.NOT_OURS
                    if (height <= 0) queue.addLast(prev)
                }
            }
            return Verdict.SPENDABLE
        }

        private suspend fun heightsOf(address: String): Map<String, Long> =
            heights.getOrPut(address) {
                history.history(address).associate { it.tx_hash.lowercase() to it.height }
            }

        /** The transaction if its bytes hash to [txid], null otherwise. */
        private suspend fun verified(txid: String): Transaction? {
            val key = txid.lowercase()
            if (key in transactions) return transactions[key]
            val hex = try {
                parents.rawTransactionHex(key)
            } catch (e: ElectrumException.NetworkError) {
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val tx = hex?.let {
                try {
                    Transaction(params, Utils.HEX.decode(it.trim().lowercase()))
                } catch (_: Exception) {
                    null
                }
            }?.takeIf { it.txId.toString().equals(key, ignoreCase = true) }
            transactions[key] = tx
            return tx
        }
    }

    companion object {
        /** At most this many unconfirmed transactions upstream of a coin, its parent included. */
        const val MAX_UNCONFIRMED_ANCESTORS = 10

        /** hash160 of the public key pushed last by a P2PKH scriptSig, or null. */
        internal fun signerHash160(input: TransactionInput): ByteArray? = try {
            val chunks = input.scriptSig.chunks
            val pubKey = chunks.lastOrNull()?.data
            if (chunks.size == 2 && pubKey != null && (pubKey.size == 33 || pubKey.size == 65)) {
                Utils.sha256hash160(pubKey)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }
}
