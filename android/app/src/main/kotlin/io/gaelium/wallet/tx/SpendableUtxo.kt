package io.gaelium.wallet.tx

import io.gaelium.wallet.keys.GaeliumKey

/**
 * An UTXO that we own and can spend, i.e. paired with the private key
 * of the address that received it.
 *
 * This is the input format for TransactionBuilder: it needs both the
 * UTXO reference (which transaction, which output index, how much) and
 * the private key material to sign the input that will consume it.
 *
 * @property txHash the transaction hash where this UTXO lives (as
 *   returned by Electrum listunspent)
 * @property txPos the output index within that transaction (vout)
 * @property valueSats the amount in satoshis
 * @property key the private key of the address that owns this UTXO
 */
data class SpendableUtxo(
    val txHash: String,
    val txPos: Int,
    val valueSats: Long,
    val key: GaeliumKey,
)
