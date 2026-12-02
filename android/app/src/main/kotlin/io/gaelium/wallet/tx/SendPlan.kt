package io.gaelium.wallet.tx

import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.keys.GaeliumKey
import io.gaelium.wallet.wallet.Wallet
import org.bitcoinj.core.Address
import org.bitcoinj.core.Transaction

/**
 * A transaction built and signed BEFORE the confirmation dialog. The
 * dialog shows exactly these numbers, and Confirm broadcasts exactly
 * [hex]: what the user approves is what is sent.
 */
class SendPlan(
    val transaction: Transaction,
    val hex: String,
    val recipient: Address,
    val amountSats: Long,
    /** Real fee of [transaction]: verified inputs minus outputs. */
    val feeSats: Long,
    val inputCount: Int,
    /** The wallet this plan was built for (lock guard). */
    val wallet: Wallet,
    /** The account it spends from (guard: another active account voids it). */
    val account: Int = 0,
) {
    val totalDebitSats: Long get() = Amounts.add(amountSats, feeSats)
}

/**
 * Same path as [buildVerifiedTransaction] (parent verification, then the same
 * builder), keeping the verified values so the real fee can be read from
 * the transaction actually built. The fee model of the builder is not
 * duplicated: fee = sum(verified inputs) - sum(outputs).
 */
suspend fun planVerifiedSend(
    utxos: List<Utxo>,
    sourceKey: GaeliumKey,
    wallet: Wallet,
    recipient: Address,
    amountSats: Long,
    verifier: UtxoParentVerifier,
    builder: TransactionBuilder,
    /** Index of the account of [sourceKey]. */
    account: Int = 0,
): SendPlan {
    val verified = verifier.verifyValues(utxos, sourceKey.address)
    // The coins were CHOSEN on the values the server announced.
    // If a verified value differs, the server lied and the choice itself is
    // unreliable: refuse rather than send with a distorted selection.
    utxos.zip(verified).forEach { (announced, real) ->
        if (announced.value != real.valueSats) {
            throw InconsistentServerDataException(
                "announced ${announced.value} for ${announced.tx_hash}:${announced.tx_pos}, parent says ${real.valueSats}",
            )
        }
    }
    checkBuilderTotals(verified, amountSats)
    val tx = builder.build(
        inputs = verified.map { it.toSpendable(sourceKey) },
        destinations = listOf(recipient to amountSats),
        changeAddress = sourceKey.address,
    )
    val inputsSats = Amounts.sumOf(verified) { it.valueSats }
    val outputsSats = Amounts.sumOf(tx.outputs) { it.value.value }
    return SendPlan(
        transaction = tx,
        hex = builder.toHex(tx),
        recipient = recipient,
        amountSats = amountSats,
        feeSats = Amounts.subtract(inputsSats, outputsSats),
        inputCount = verified.size,
        wallet = wallet,
        account = account,
    )
}

/**
 * TransactionBuilder is not modified (its fee model and arithmetic stay
 * as they are), so the totals it computes are checked here, BEFORE build:
 * the sum of the inputs and amount + the largest fee it can require
 * (two outputs). If both fit in a Long, every operation of build fits too
 * (its other operations are differences of ordered positive numbers).
 */
internal fun checkBuilderTotals(inputs: List<VerifiedUtxo>, amountSats: Long) {
    Amounts.sumOf(inputs) { it.valueSats }
    Amounts.add(amountSats, CoinSelector.modelFee(inputs.size, 2))
}

/** Coins of an address (blockchain.scripthash.listunspent). */
fun interface UtxoSource {
    suspend fun listUnspent(address: String): List<Utxo>
}

/** Broadcasts a raw signed transaction; returns its txid. */
fun interface TransactionBroadcaster {
    suspend fun broadcast(rawHex: String): String
}
