package io.gaelium.wallet.ui.send

import java.math.BigDecimal

/**
 * Reads a GAEL amount typed by the user, with the same grammar as the iOS
 * wallet (SendViewModel.parseGael, commits 0beb440 and 9f28f43).
 *
 * - "." and "," both mean the decimal separator; a single separator is
 *   ALWAYS decimal, so "1,000" is one GAEL (it errs a thousand times too
 *   low, never too high; the opposite convention would turn "10.5" into 105).
 * - Refused, never repaired: both separators, a repeated separator,
 *   whitespace inside the number, a trailing separator, any other
 *   character, more than 8 decimals, zero or less, more than Long.MAX_VALUE sats.
 * - Only whitespace AROUND the number is ignored (it cannot change a value).
 * - Exact decimal arithmetic: nothing is ever rounded.
 *
 * The field keeps exactly what was typed; only this reading ignores the edges.
 */
object AmountParser {

    enum class Refusal {
        EMPTY,
        CONTAINS_WHITESPACE,
        UNEXPECTED_CHARACTER,
        SEPARATOR_CONFUSION,
        TRAILING_SEPARATOR,
        NOT_POSITIVE,
        FINER_THAN_A_SATOSHI,
        TOO_LARGE,
    }

    sealed interface Result {
        data class Ok(val sats: Long) : Result
        data class Refused(val reason: Refusal) : Result
    }

    private val SATS_PER_GAEL = BigDecimal("100000000")

    fun parseGael(text: String): Result {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Result.Refused(Refusal.EMPTY)
        if (trimmed.any { it.isWhitespace() }) return Result.Refused(Refusal.CONTAINS_WHITESPACE)

        var digits = 0
        var separators = 0
        var sawDot = false
        var sawComma = false
        for (c in trimmed) {
            when (c) {
                in '0'..'9' -> digits++ // ASCII digits only
                '.' -> { sawDot = true; separators++ }
                ',' -> { sawComma = true; separators++ }
                else -> return Result.Refused(Refusal.UNEXPECTED_CHARACTER)
            }
        }
        if (sawDot && sawComma) return Result.Refused(Refusal.SEPARATOR_CONFUSION)
        if (separators > 1) return Result.Refused(Refusal.SEPARATOR_CONFUSION)
        if (digits == 0) return Result.Refused(Refusal.UNEXPECTED_CHARACTER)
        if (trimmed.last() == '.' || trimmed.last() == ',') return Result.Refused(Refusal.TRAILING_SEPARATOR)

        // At most one separator, and it is the decimal one: renaming it
        // cannot change the value.
        val gael = BigDecimal(trimmed.replace(',', '.'))
        if (gael.signum() <= 0) return Result.Refused(Refusal.NOT_POSITIVE)

        val scaled = gael.multiply(SATS_PER_GAEL)
        if (scaled.stripTrailingZeros().scale() > 0) return Result.Refused(Refusal.FINER_THAN_A_SATOSHI)
        return try {
            Result.Ok(scaled.longValueExact())
        } catch (_: ArithmeticException) {
            Result.Refused(Refusal.TOO_LARGE)
        }
    }

    /** The amount in sats, or null whatever the reason. */
    fun gaelToSats(text: String): Long? = (parseGael(text) as? Result.Ok)?.sats

    /** The sentence shown under the amount field, one per refusal. */
    fun message(reason: Refusal): String = when (reason) {
        Refusal.EMPTY, Refusal.NOT_POSITIVE -> "Amount must be a positive number"
        Refusal.SEPARATOR_CONFUSION -> "Use a single decimal separator, either . or ,"
        Refusal.CONTAINS_WHITESPACE -> "Remove the spaces: thousands separators are not accepted"
        Refusal.UNEXPECTED_CHARACTER -> "Use only digits and one decimal separator"
        Refusal.TRAILING_SEPARATOR -> "Add the decimals after the separator, or remove it"
        Refusal.FINER_THAN_A_SATOSHI -> "At most 8 decimal places"
        Refusal.TOO_LARGE -> "Amount is too large"
    }
}
