package io.gaelium.wallet.tx

import io.gaelium.wallet.electrum.ElectrumException
import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.keys.GaeliumKey
import io.gaelium.wallet.network.GaeliumMainNetParams
import org.bitcoinj.core.Address
import org.bitcoinj.core.NetworkParameters
import org.bitcoinj.core.Transaction
import org.bitcoinj.core.Utils
import org.bitcoinj.script.ScriptBuilder

/** Raw parent transaction bytes, as hex, for a txid (blockchain.transaction.get). */
fun interface RawTransactionSource {
    suspend fun rawTransactionHex(txid: String): String
}

/** A coin whose value was read from its own parent transaction. */
data class VerifiedUtxo(
    val txHash: String,
    val txPos: Int,
    val valueSats: Long,
) {
    fun toSpendable(key: GaeliumKey): SpendableUtxo =
        SpendableUtxo(txHash = txHash, txPos = txPos, valueSats = valueSats, key = key)
}

/**
 * The server's data does not hold together (wrong parent, missing output,
 * output that does not pay us, unreadable bytes). Nothing is built.
 */
class InconsistentServerDataException(val detail: String) : Exception(USER_MESSAGE) {
    companion object {
        const val USER_MESSAGE = "The server returned inconsistent data. Nothing was sent. Try again later."
    }
}

/**
 * Trustless check of the coins listed by blockchain.scripthash.listunspent.
 *
 * A legacy signature does not commit to the value of the coin it spends.
 * If a server under-declares a coin, the change is computed on the
 * declared value and the difference silently goes to the miner as fee. So
 * the value announced by the server is never used: for each coin, the
 * parent transaction is fetched, its txid is RECOMPUTED from the bytes
 * received (bitcoinj getTxId, which excludes the segwit witness) and must
 * equal the txid asked for. No server can forge bytes that hash to a
 * chosen txid. The value and the script are then read from
 * parent.outputs[tx_pos], and the script must pay our own address.
 *
 * Each parent is fetched once, even if it provides several coins.
 */
class UtxoParentVerifier(
    private val source: RawTransactionSource,
    private val params: NetworkParameters = GaeliumMainNetParams.instance,
) {

    /**
     * @return the same coins, in the same order, with the value read from
     *         their parent transaction
     * @throws InconsistentServerDataException if any coin fails a check
     * @throws ElectrumException.NetworkError unchanged if a parent cannot be fetched
     */
    suspend fun verifyValues(utxos: List<Utxo>, ourAddress: Address): List<VerifiedUtxo> {
        val ourScript = ScriptBuilder.createOutputScript(ourAddress).program
        val seen = HashSet<Pair<String, Int>>()
        for (u in utxos) {
            if (!TXID_FORMAT.matches(u.tx_hash)) inconsistent("malformed txid ${u.tx_hash}")
            if (u.tx_pos < 0) inconsistent("negative output index ${u.tx_pos}")
            if (!seen.add(u.tx_hash to u.tx_pos)) inconsistent("coin listed twice ${u.tx_hash}:${u.tx_pos}")
        }

        val parents = HashMap<String, Transaction>()
        return utxos.map { u ->
            val parent = parents.getOrPut(u.tx_hash) { fetchVerifiedParent(u.tx_hash) }
            if (u.tx_pos >= parent.outputs.size) {
                inconsistent("output ${u.tx_pos} absent from ${u.tx_hash} (${parent.outputs.size} outputs)")
            }
            val output = parent.getOutput(u.tx_pos.toLong())
            if (!output.scriptBytes.contentEquals(ourScript)) {
                inconsistent("output ${u.tx_hash}:${u.tx_pos} does not pay our address")
            }
            val value = output.value.value
            if (value <= 0) inconsistent("non-positive value in ${u.tx_hash}:${u.tx_pos}")
            VerifiedUtxo(txHash = u.tx_hash, txPos = u.tx_pos, valueSats = value)
        }
    }

    private suspend fun fetchVerifiedParent(txid: String): Transaction {
        val hex = try {
            source.rawTransactionHex(txid)
        } catch (e: ElectrumException.NetworkError) {
            throw e // network error: reported as is
        } catch (e: Exception) {
            inconsistent("server could not provide parent $txid: ${e.message}")
        }
        val parent = try {
            Transaction(params, Utils.HEX.decode(hex.trim()))
        } catch (e: Exception) {
            inconsistent("parent $txid is unreadable")
        }
        val recomputed = parent.txId.toString()
        if (!recomputed.equals(txid, ignoreCase = true)) {
            inconsistent("parent bytes hash to $recomputed, not $txid")
        }
        return parent
    }

    private fun inconsistent(detail: String): Nothing = throw InconsistentServerDataException(detail)

    companion object {
        private val TXID_FORMAT = Regex("^[0-9a-fA-F]{64}$")
    }
}

/**
 * The send path between the coin list and the transaction builder: the
 * listed coins are verified against their parents, then the SAME builder
 * builds and signs the transaction from the verified list.
 */
suspend fun buildVerifiedTransaction(
    utxos: List<Utxo>,
    sourceKey: GaeliumKey,
    destinations: List<Pair<Address, Long>>,
    verifier: UtxoParentVerifier,
    builder: TransactionBuilder,
): Transaction {
    val verified = verifier.verifyValues(utxos, sourceKey.address)
    destinations.forEach { (_, amount) -> checkBuilderTotals(verified, amount) }
    Amounts.sumOf(destinations) { it.second }
    val spendable = verified.map { it.toSpendable(sourceKey) }
    return builder.build(
        inputs = spendable,
        destinations = destinations,
        changeAddress = sourceKey.address,
    )
}
