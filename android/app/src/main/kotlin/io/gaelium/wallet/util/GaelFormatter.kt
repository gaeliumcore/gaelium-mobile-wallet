package io.gaelium.wallet.util

/**
 * Pure-Kotlin GAEL amount formatter. No Android dependencies, testable on JVM.
 *
 * Three-tier rule:
 * - < 1 000 GAEL: 8 full decimals, no thousands separator
 * - >= 1 000 GAEL: thin-space thousands separator, 2 decimals (truncated, never rounded)
 *
 * Full mode always uses 8 decimals, with thousands separator when >= 1 000.
 */
object GaelFormatter {

    private const val THIN_SPACE = "\u2009"
    private const val SATS_PER_GAEL = 100_000_000L
    private const val THRESHOLD_SATS = 1_000L * SATS_PER_GAEL

    /**
     * Adaptive formatting for Home balance, tx cards.
     * < 1000 GAEL: 8 decimals. >= 1000 GAEL: 2 decimals truncated + thousands sep.
     */
    fun formatGaelAdaptive(sats: Long): String {
        val negative = sats < 0
        val absSats = if (sats == Long.MIN_VALUE) Long.MAX_VALUE else kotlin.math.abs(sats)
        val prefix = if (negative) "-" else ""

        return if (absSats < THRESHOLD_SATS) {
            prefix + formatFull8(absSats)
        } else {
            prefix + formatTruncated2(absSats)
        }
    }

    /**
     * Full 8-decimal formatting for TxDetailScreen and balance detail dialog.
     * Always 8 decimals. Thousands separator applied when >= 1000 GAEL.
     */
    fun formatGaelFull(sats: Long): String {
        val negative = sats < 0
        val absSats = if (sats == Long.MIN_VALUE) Long.MAX_VALUE else kotlin.math.abs(sats)
        val prefix = if (negative) "-" else ""

        val wholePart = absSats / SATS_PER_GAEL
        val remainder = absSats % SATS_PER_GAEL
        val decimals = "%08d".format(remainder)
        val wholeStr = if (wholePart >= 1_000) insertThousandsSep(wholePart) else wholePart.toString()

        return "$prefix$wholeStr.$decimals"
    }

    private fun formatFull8(absSats: Long): String {
        val wholePart = absSats / SATS_PER_GAEL
        val remainder = absSats % SATS_PER_GAEL
        return "$wholePart.${"%08d".format(remainder)}"
    }

    private fun formatTruncated2(absSats: Long): String {
        val wholePart = absSats / SATS_PER_GAEL
        val remainder = absSats % SATS_PER_GAEL
        // Truncate to 2 decimals: take first 2 digits of the 8-digit remainder
        val twoDecimals = remainder / 1_000_000 // integer division = truncation
        val wholeStr = insertThousandsSep(wholePart)
        return "$wholeStr.${"%02d".format(twoDecimals)}"
    }

    private fun insertThousandsSep(n: Long): String {
        val s = n.toString()
        val sb = StringBuilder()
        val offset = s.length % 3
        for (i in s.indices) {
            if (i > 0 && (i - offset) % 3 == 0) {
                sb.append(THIN_SPACE)
            }
            sb.append(s[i])
        }
        return sb.toString()
    }
}
