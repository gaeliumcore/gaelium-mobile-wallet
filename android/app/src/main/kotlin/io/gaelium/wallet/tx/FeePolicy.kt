package io.gaelium.wallet.tx

/**
 * Fee limits applied to every send, in one place (same rules as
 * the iOS wallet).
 *
 * - Above [MAX_FEE_SATS] (1 GAEL) the send is refused, with no way to
 *   confirm it.
 * - Above [WARN_FEE_PERCENT] % of the amount AND above
 *   [WARN_FEE_FLOOR_SATS] (0.1 GAEL) a warning is shown; confirming stays
 *   possible.
 */
object FeePolicy {
    const val MAX_FEE_SATS: Long = 100_000_000L
    const val WARN_FEE_PERCENT: Long = 10L
    const val WARN_FEE_FLOOR_SATS: Long = 10_000_000L

    // ---- Spend limits, kept here so every limit lives in one place ----

    /** At most this many coins in one transaction (Max uses this many, largest first). */
    const val MAX_INPUTS_PER_TX: Int = 100

    /** A coin needs at least this many confirmations to be spent. */
    const val MIN_CONFIRMATIONS: Int = 1

    /**
     * A mining reward (coinbase) needs this many confirmations: the daemon's
     * COINBASE_MATURITY, checked as (tip + 1) - height >= 100, that is
     * tip - height + 1 >= 100 (consensus/tx_verify.cpp, validation.cpp GetSpendHeight).
     */
    const val COINBASE_MATURITY: Int = 100

    sealed interface Decision {
        data object Ok : Decision

        /** [percent] = fee as a whole percentage of the amount, rounded down. */
        data class Warn(val percent: Long) : Decision

        data object Refused : Decision
    }

    fun evaluate(feeSats: Long, amountSats: Long): Decision {
        if (feeSats > MAX_FEE_SATS) return Decision.Refused
        // feeSats <= 1 GAEL here, so feeSats * 100 fits. amount * 10 may not
        // fit: if it overflows, the amount is above 9.2e17 sats and the
        // ratio is certainly not reached. Exact decision, never an exception.
        val amountTimesPercent = try {
            Math.multiplyExact(amountSats, WARN_FEE_PERCENT)
        } catch (_: ArithmeticException) {
            Long.MAX_VALUE
        }
        val aboveRatio = feeSats * 100 > amountTimesPercent
        if (aboveRatio && feeSats > WARN_FEE_FLOOR_SATS) {
            val percent = if (amountSats > 0) feeSats * 100 / amountSats else Long.MAX_VALUE
            return Decision.Warn(percent)
        }
        return Decision.Ok
    }
}
