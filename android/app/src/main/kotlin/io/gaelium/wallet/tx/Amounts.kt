package io.gaelium.wallet.tx

/**
 * Overflow-checked arithmetic on amounts in satoshis.
 *
 * Amounts that come from a server (coin lists, histories) are not trusted:
 * a value near Long.MAX_VALUE would make a plain `+` wrap around to a wrong,
 * possibly negative, total. No real amount of the chain comes anywhere near
 * that (the whole supply is about 2.1e15 sats), so an overflow can only mean
 * inconsistent data: it is reported as [InconsistentServerDataException],
 * never as a wrong value and never as a crash.
 */
object Amounts {

    fun add(a: Long, b: Long): Long = try {
        Math.addExact(a, b)
    } catch (_: ArithmeticException) {
        overflow("$a + $b")
    }

    fun subtract(a: Long, b: Long): Long = try {
        Math.subtractExact(a, b)
    } catch (_: ArithmeticException) {
        overflow("$a - $b")
    }

    fun sum(values: Iterable<Long>): Long = values.fold(0L) { acc, v -> add(acc, v) }

    inline fun <T> sumOf(items: Iterable<T>, value: (T) -> Long): Long {
        var total = 0L
        for (item in items) total = add(total, value(item))
        return total
    }

    /**
     * A server amount in GAEL, read EXACTLY from the text of the JSON number
     * itself: no double anywhere, the result is the integer number of
     * sats. Refused (never rounded): not a number, negative, more than 8
     * decimals, or beyond Long.
     */
    fun serverGaelToSats(jsonNumberText: String): Long {
        val gael = try {
            java.math.BigDecimal(jsonNumberText.trim())
        } catch (_: NumberFormatException) {
            overflow("server amount '$jsonNumberText' is not a number")
        }
        if (gael.signum() < 0) overflow("server amount $jsonNumberText is negative")
        val sats = gael.movePointRight(8)
        if (sats.stripTrailingZeros().scale() > 0) overflow("server amount $jsonNumberText is finer than a satoshi")
        return try {
            sats.longValueExact()
        } catch (_: ArithmeticException) {
            overflow("server amount $jsonNumberText")
        }
    }

    /** Message for a screen that only displays (nothing is sent from there). */
    const val DISPLAY_MESSAGE = "The server returned inconsistent data. Try again later."

    private const val SATS_PER_GAEL = 100_000_000.0

    private fun overflow(what: String): Nothing =
        throw InconsistentServerDataException("amount out of range: $what")
}
