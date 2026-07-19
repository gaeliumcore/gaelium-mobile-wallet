package io.gaelium.wallet.electrum

/**
 * Server-pushed notification for a scripthash status change.
 *
 * Emitted when the ElectrumX server sends a blockchain.scripthash.subscribe
 * notification, indicating that the transaction history for [scripthash]
 * has changed (new tx in mempool, tx confirmed, etc.).
 *
 * @property scripthash the Electrum scripthash (64 hex chars)
 * @property status the new status hash, or null if no history
 */
data class ScripthashNotification(
    val scripthash: String,
    val status: String?,
)
