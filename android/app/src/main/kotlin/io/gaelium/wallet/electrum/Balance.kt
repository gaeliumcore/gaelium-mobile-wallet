package io.gaelium.wallet.electrum

import kotlinx.serialization.Serializable

/**
 * Typed response of blockchain.scripthash.get_balance.
 *
 * Both values are amounts in satoshis (10^-8 GAEL). Gaelium follows the
 * Bitcoin convention of 8 decimal places, so 1 GAEL = 100_000_000 satoshis.
 *
 * Reference wire format:
 *   {"confirmed": 1000000000000, "unconfirmed": 0}
 *
 * @property confirmed satoshis included in confirmed blocks
 * @property unconfirmed satoshis seen in the mempool but not yet confirmed
 */
@Serializable
data class Balance(
    val confirmed: Long,
    val unconfirmed: Long,
) {
    /** Total balance including unconfirmed, in satoshis. */
    val totalSatoshis: Long get() = confirmed + unconfirmed

    /** Total balance including unconfirmed, in whole GAEL (may lose precision on display). */
    val totalGael: Double get() = totalSatoshis / 100_000_000.0
}
