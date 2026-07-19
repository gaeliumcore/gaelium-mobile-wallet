package io.gaelium.wallet.electrum

import kotlinx.serialization.Serializable

/**
 * One unspent transaction output belonging to a scripthash, as returned
 * by blockchain.scripthash.listunspent.
 *
 * Reference wire format:
 *   {"tx_hash": "abcd...", "tx_pos": 0, "height": 12345, "value": 100000000}
 *
 * @property tx_hash the transaction hash containing the UTXO
 * @property tx_pos the output index (vout) in the transaction
 * @property height the block height where the tx was confirmed,
 *   0 or negative for mempool
 * @property value the UTXO amount in satoshis
 */
@Serializable
data class Utxo(
    val tx_hash: String,
    val tx_pos: Int,
    val height: Long,
    val value: Long,
)
