package io.gaelium.wallet.ui.send

import io.gaelium.wallet.ui.send.AmountParser.Refusal
import io.gaelium.wallet.ui.send.AmountParser.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

/**
 * "." and "," are both the decimal separator, ambiguity is
 * refused, nothing is cleaned silently. Same inputs as the iOS tests
 * (mirror GaeliumWalletTests/SendValidationTests.swift).
 */
class AmountParserTest {

    private fun sats(text: String) = AmountParser.gaelToSats(text)
    private fun refusal(text: String) = (AmountParser.parseGael(text) as Result.Refused).reason

    @Test
    fun `the matrix of the bloc`() {
        assertEquals(150_000_000L, sats("1,5"))
        assertEquals(50_000_000L, sats("0,5"))
        assertEquals(150_000_000L, sats("1.5"))
        assertEquals(Refusal.SEPARATOR_CONFUSION, refusal("1,5.0"))
        assertEquals(Refusal.SEPARATOR_CONFUSION, refusal("1,,5"))
        assertEquals(Refusal.CONTAINS_WHITESPACE, refusal("1 5"))
        assertEquals(150_000_000L, sats(" 1.5 "))
        assertEquals(Refusal.FINER_THAN_A_SATOSHI, refusal("0.123456789"))
        assertEquals(Refusal.FINER_THAN_A_SATOSHI, refusal("1,000000001"))
    }

    @Test
    fun `the values of the iOS tests`() {
        val expected = listOf(
            "1" to 100_000_000L, "0.00000001" to 1L, "1234.56789" to 123_456_789_000L,
            "0.5" to 50_000_000L, "0.1" to 10_000_000L, "0.07" to 7_000_000L,
            "92233720.36854775" to 9_223_372_036_854_775L, "1,5" to 150_000_000L,
            "10,5" to 1_050_000_000L, "209,1" to 20_910_000_000L, "0,5" to 50_000_000L,
            ",5" to 50_000_000L, ".5" to 50_000_000L, "1.000" to 100_000_000L, "1,000" to 100_000_000L,
            "92233720,36854775" to 9_223_372_036_854_775L,
            " 10.5 " to 1_050_000_000L, "10.5\n" to 1_050_000_000L, "\t10,5 " to 1_050_000_000L,
            "\n\t 209,1 \r\n" to 20_910_000_000L,
        )
        for ((text, value) in expected) assertEquals(text, value, sats(text))

        val refused = listOf(
            "", "0", "0.0", "-1", "0.000000001", "1.2.3", "abc", "1e5", "99999999999999999999",
            "1,000.5", "1.000,5", "1,2,3", "1 000", "1 000,5", "10,", "10.", ",", ".",
            "0,0", "209١", "0,000000001", "   ", "  \n\t ",
        )
        for (text in refused) assertNull("$text must be refused, not cleaned", sats(text))
    }

    @Test
    fun `each refusal carries its own reason, as on iOS`() {
        assertEquals(Refusal.SEPARATOR_CONFUSION, refusal("1,000.5"))
        assertEquals(Refusal.SEPARATOR_CONFUSION, refusal("1,2,3"))
        assertEquals(Refusal.CONTAINS_WHITESPACE, refusal("1 000"))
        assertEquals(Refusal.TRAILING_SEPARATOR, refusal("10,"))
        assertEquals(Refusal.UNEXPECTED_CHARACTER, refusal("abc"))
        assertEquals(Refusal.NOT_POSITIVE, refusal("0"))
        assertEquals(Refusal.FINER_THAN_A_SATOSHI, refusal("0,000000001"))
        assertEquals(Refusal.EMPTY, refusal("  \n\t "))
        assertEquals(Refusal.TOO_LARGE, refusal("99999999999999999999"))
        for (text in listOf("1 000", "10,5 GAEL", "1 0.5", " 1 000 ", "1\t000", "1 000,5")) {
            assertEquals(text, Refusal.CONTAINS_WHITESPACE, refusal(text))
        }
    }

    @Test
    fun `every refusal has a clear message`() {
        assertEquals("Use a single decimal separator, either . or ,", AmountParser.message(Refusal.SEPARATOR_CONFUSION))
        assertEquals("Remove the spaces: thousands separators are not accepted", AmountParser.message(Refusal.CONTAINS_WHITESPACE))
        assertEquals("At most 8 decimal places", AmountParser.message(Refusal.FINER_THAN_A_SATOSHI))
        assertEquals("Amount must be a positive number", AmountParser.message(Refusal.NOT_POSITIVE))
        Refusal.values().forEach { assert(AmountParser.message(it).isNotBlank()) }
    }

    /**
     * Wide sweep against an independent INTEGER computation (no BigDecimal):
     * whole part, then the decimals padded to 8 digits.
     */
    @Test
    fun `wide sweep agrees with integer arithmetic, zero divergence`() {
        val random = Random(20261126)
        var checked = 0
        var divergences = 0
        repeat(200_000) {
            val whole = random.nextLong(0, 92_233_720_368L)
            val decimals = random.nextInt(0, 10) // 9 decimals must be refused
            val frac = buildString { repeat(decimals) { append('0' + random.nextInt(10)) } }
            val sep = if (random.nextBoolean()) "." else ","
            val text = if (decimals == 0) "$whole" else "$whole$sep$frac"
            val expected: Long? = when {
                decimals > 8 -> if (frac.trimEnd('0').length > 8) null else integerSats(whole, frac.take(8))
                else -> integerSats(whole, frac)
            }?.takeIf { it > 0 }
            if (sats(text) != expected) divergences++
            checked++
        }
        println("[amount-parser] amount sweep: $checked inputs, $divergences divergences")
        assertEquals(0, divergences)
    }

    /** whole * 10^8 + frac padded right to 8 digits, in Long, or null on overflow. */
    private fun integerSats(whole: Long, frac: String): Long? {
        var f = 0L
        for (i in 0 until 8) f = f * 10 + (if (i < frac.length) frac[i] - '0' else 0)
        val w = try { Math.multiplyExact(whole, 100_000_000L) } catch (_: ArithmeticException) { return null }
        return try { Math.addExact(w, f) } catch (_: ArithmeticException) { null }
    }
}
