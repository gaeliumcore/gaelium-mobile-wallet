package io.gaelium.wallet.electrum

import kotlinx.serialization.Serializable

/**
 * One entry of a scripthash transaction history, as returned by
 * blockchain.scripthash.get_history.
 *
 * Reference wire format:
 *   {"tx_hash": "abcd...", "height": 12345, "fee": 1000}
 *
 * The [fee] field is only present for mempool entries (height <= 0),
 * so it is nullable here.
 *
 * @property tx_hash the transaction hash, lowercase hex (64 chars)
 * @property height the block height where the tx was included,
 *   0 or negative for mempool
 * @property fee optional mempool fee in satoshis (mempool entries only)
 */
@Serializable
data class TxHistoryEntry(
    val tx_hash: String,
    val height: Long,
    val fee: Long? = null,
)
