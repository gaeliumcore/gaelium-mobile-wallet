package io.gaelium.wallet.tx

import io.gaelium.wallet.network.GaeliumMainNetParams
import org.bitcoinj.core.Address
import org.bitcoinj.core.Coin
import org.bitcoinj.core.NetworkParameters
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.core.Transaction
import org.bitcoinj.core.TransactionInput
import org.bitcoinj.core.TransactionOutPoint
import org.bitcoinj.crypto.TransactionSignature
import org.bitcoinj.core.Utils
import org.bitcoinj.script.ScriptBuilder

/**
 * Build and sign Gaelium transactions.
 *
 * Design:
 *  - The caller provides SpendableUtxos (UTXO + owning key) and a list of
 *    destinations (address + amount).
 *  - Fee is computed from a fee rate (sats per kB), estimated from the
 *    projected size of the transaction.
 *  - Any leftover value is sent back to a change address specified by
 *    the caller.
 *
 * Notes:
 *  - No coin selection heuristic here. The caller decides which UTXOs
 *    to spend. TransactionBuilder just assembles what was picked.
 *  - Gaelium has no SegWit, all inputs are legacy P2PKH.
 *  - The signed transaction is ready to be broadcast via
 *    ElectrumClient.broadcastTransaction.
 */
class TransactionBuilder(
    private val params: NetworkParameters = GaeliumMainNetParams.instance,
    private val feeSatsPerKb: Long = DEFAULT_FEE_SATS_PER_KB,
) {

    /**
     * Build a signed transaction spending [inputs] to send to [destinations],
     * returning the change (if any) to [changeAddress].
     *
     * @param inputs the UTXOs to spend, with their owning keys
     * @param destinations list of (address, amount in satoshis) to pay
     * @param changeAddress where to send the leftover value (after fees)
     * @return a signed [Transaction] ready to broadcast
     * @throws IllegalArgumentException if inputs cannot cover destinations + fee
     * @throws IllegalArgumentException if change would be dust (below 546 sats)
     *   and cannot be added to fee cleanly
     */
    fun build(
        inputs: List<SpendableUtxo>,
        destinations: List<Pair<Address, Long>>,
        changeAddress: Address,
    ): Transaction {
        require(inputs.isNotEmpty()) { "Must provide at least one input" }
        require(destinations.isNotEmpty()) { "Must provide at least one destination" }
        destinations.forEach { (_, amount) ->
            require(amount >= DUST_THRESHOLD_SATS) {
                "Destination amount $amount is dust (below $DUST_THRESHOLD_SATS sats)"
            }
        }

        val totalInputSats = inputs.sumOf { it.valueSats }
        val totalOutputSats = destinations.sumOf { it.second }

        // Estimate the size to compute fee. We start with change output present
        // to avoid a chicken-and-egg problem; if change ends up being dust we
        // will remove it later and recompute.
        val projectedSize = estimateSize(
            inputCount = inputs.size,
            outputCount = destinations.size + 1,
        )
        var fee = (projectedSize * feeSatsPerKb + 999) / 1000  // round up

        val minRequired = totalOutputSats + fee
        require(totalInputSats >= minRequired) {
            "Inputs ($totalInputSats sats) do not cover outputs + fee ($minRequired sats)"
        }

        var changeSats = totalInputSats - totalOutputSats - fee
        val hasChange: Boolean

        if (changeSats < DUST_THRESHOLD_SATS) {
            // Change would be dust. Recompute fee assuming no change output
            // and absorb the tiny excess into the fee.
            val sizeNoChange = estimateSize(
                inputCount = inputs.size,
                outputCount = destinations.size,
            )
            val feeNoChange = (sizeNoChange * feeSatsPerKb + 999) / 1000
            require(totalInputSats >= totalOutputSats + feeNoChange) {
                "Inputs cannot cover outputs even without change output"
            }
            fee = totalInputSats - totalOutputSats
            changeSats = 0
            hasChange = false
        } else {
            hasChange = true
        }

        // Build the transaction.
        val tx = Transaction(params)

        // Outputs first (destinations, then optional change).
        destinations.forEach { (address, amount) ->
            tx.addOutput(Coin.valueOf(amount), address)
        }
        if (hasChange) {
            tx.addOutput(Coin.valueOf(changeSats), changeAddress)
        }

        // Add all inputs FIRST (unsigned) so the tx structure is final
        // before any signature is computed. addSignedInput signs at add-time,
        // which invalidates earlier signatures when later inputs change the
        // transaction hash.
        inputs.forEach { utxo ->
            val outPoint = TransactionOutPoint(
                params,
                utxo.txPos.toLong(),
                Sha256Hash.wrap(utxo.txHash),
            )
            tx.addInput(TransactionInput(params, tx, ByteArray(0), outPoint))
        }

        // Now sign each input against the complete transaction.
        inputs.forEachIndexed { index, utxo ->
            val scriptPubKey = ScriptBuilder.createOutputScript(utxo.key.address)
            val hash = tx.hashForSignature(index, scriptPubKey, Transaction.SigHash.ALL, false)
            val ecSig = utxo.key.asECKey().sign(hash)
            val txSig = TransactionSignature(ecSig, Transaction.SigHash.ALL, false)
            tx.getInput(index.toLong()).scriptSig =
                ScriptBuilder.createInputScript(txSig, utxo.key.asECKey())
        }

        return tx
    }

    /**
     * Serialize a transaction to raw hex ready for broadcast.
     */
    fun toHex(tx: Transaction): String =
        Utils.HEX.encode(tx.bitcoinSerialize())

    companion object {
        /**
         * Default fee rate in satoshis per kilobyte.
         * Gaelium daemon minrelaytxfee = 0.01 GAEL/kB = 1 000 000 sat/kB.
         * A typical 1-input 2-output P2PKH tx (~226 bytes) costs ~226 000
         * sats (0.00226 GAEL) at this rate.
         */
        const val DEFAULT_FEE_SATS_PER_KB: Long = 1_000_000L

        /**
         * Bitcoin-standard dust threshold in satoshis. Below this, an output
         * is considered dust and the daemon may refuse to relay the tx.
         */
        const val DUST_THRESHOLD_SATS: Long = 546L

        /**
         * Estimate the size in bytes of a signed P2PKH transaction with the
         * given number of inputs and outputs. Values from Bitcoin/Gaelium
         * standard: ~148 bytes per P2PKH input, ~34 bytes per P2PKH output,
         * plus 10 bytes overhead.
         */
        fun estimateSize(inputCount: Int, outputCount: Int): Int =
            10 + 148 * inputCount + 34 * outputCount
    }
}
