package io.gaelium.wallet.ui.send

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Tests for [SendViewModel.gaelToSats] — BigDecimal conversion from
 * user-entered GAEL string to exact satoshi Long value.
 *
 * These tests specifically cover the floating-point precision edge cases
 * that motivated the migration from Double to BigDecimal (CRITICAL-2).
 */
class SendAmountConversionTest {

    @Test
    fun `1 GAEL is exactly 100_000_000 sats`() {
        assertEquals(100_000_000L, SendViewModel.gaelToSats("1.0"))
        assertEquals(100_000_000L, SendViewModel.gaelToSats("1"))
        assertEquals(100_000_000L, SendViewModel.gaelToSats("1.00000000"))
    }

    @Test
    fun `smallest unit 0_00000001 GAEL is exactly 1 sat`() {
        assertEquals(1L, SendViewModel.gaelToSats("0.00000001"))
    }

    @Test
    fun `0_29999999 GAEL is exactly 29999999 sats (Double precision edge case)`() {
        // This is the canonical edge case: (0.29999999 * 1e8).toLong() == 29999998 with Double
        assertEquals(29_999_999L, SendViewModel.gaelToSats("0.29999999"))
    }

    @Test
    fun `0_12345678 GAEL is exactly 12345678 sats`() {
        assertEquals(12_345_678L, SendViewModel.gaelToSats("0.12345678"))
    }

    @Test
    fun `large amount 21000000 GAEL max theoretical supply`() {
        assertEquals(2_100_000_000_000_000L, SendViewModel.gaelToSats("21000000"))
    }

    @Test
    fun `empty string returns null`() {
        assertNull(SendViewModel.gaelToSats(""))
    }

    @Test
    fun `comma decimal separator is read as the decimal separator too`() {
        // Previously this returned null, and the field silently turned "1,5" into "15".
        assertEquals(150_000_000L, SendViewModel.gaelToSats("1,5"))
    }

    @Test
    fun `negative amount returns null`() {
        assertNull(SendViewModel.gaelToSats("-1.0"))
    }

    @Test
    fun `zero amount returns null`() {
        assertNull(SendViewModel.gaelToSats("0"))
        assertNull(SendViewModel.gaelToSats("0.00000000"))
    }

    @Test
    fun `non-numeric text returns null`() {
        assertNull(SendViewModel.gaelToSats("abc"))
        assertNull(SendViewModel.gaelToSats("1.0abc"))
    }

    @Test
    fun `sub-satoshi precision returns null (ArithmeticException from toLongExact)`() {
        // 0.000000001 GAEL = 0.1 sats — not representable as Long
        assertNull(SendViewModel.gaelToSats("0.000000001"))
    }

    @Test
    fun `whole number without decimal`() {
        assertEquals(500_000_000L, SendViewModel.gaelToSats("5"))
        assertEquals(1_000_000_000L, SendViewModel.gaelToSats("10"))
    }
}
