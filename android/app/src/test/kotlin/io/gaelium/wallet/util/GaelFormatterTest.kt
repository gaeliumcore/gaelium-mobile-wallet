package io.gaelium.wallet.util

import org.junit.Assert.assertEquals
import org.junit.Test

class GaelFormatterTest {

    private val T = "\u2009" // thin space

    // ── formatGaelAdaptive ──

    @Test fun `adaptive 0 sats`() =
        assertEquals("0.00000000", GaelFormatter.formatGaelAdaptive(0))

    @Test fun `adaptive 1 sat (dust)`() =
        assertEquals("0.00000001", GaelFormatter.formatGaelAdaptive(1))

    @Test fun `adaptive 0_99999999 GAEL`() =
        assertEquals("0.99999999", GaelFormatter.formatGaelAdaptive(99_999_999))

    @Test fun `adaptive 1_00000000 GAEL`() =
        assertEquals("1.00000000", GaelFormatter.formatGaelAdaptive(100_000_000))

    @Test fun `adaptive 999_99999999 GAEL`() =
        assertEquals("999.99999999", GaelFormatter.formatGaelAdaptive(99_999_999_999))

    @Test fun `adaptive 1000 GAEL truncates to 2 decimals`() =
        assertEquals("1${T}000.00", GaelFormatter.formatGaelAdaptive(100_000_000_000))

    @Test fun `adaptive 1000_00000001 GAEL truncates not rounds`() =
        assertEquals("1${T}000.00", GaelFormatter.formatGaelAdaptive(100_000_000_001))

    @Test fun `adaptive 15000 GAEL`() =
        assertEquals("15${T}000.00", GaelFormatter.formatGaelAdaptive(1_500_000_000_000))

    @Test fun `adaptive 12345_67891234 GAEL`() =
        assertEquals("12${T}345.67", GaelFormatter.formatGaelAdaptive(1_234_567_891_234))

    @Test fun `adaptive 1000000 GAEL`() =
        assertEquals("1${T}000${T}000.00", GaelFormatter.formatGaelAdaptive(100_000_000_000_000))

    @Test fun `adaptive 1000_99999999 truncates to 99 not rounds to 00`() =
        assertEquals("1${T}000.99", GaelFormatter.formatGaelAdaptive(100_099_999_999))

    @Test fun `adaptive negative small`() =
        assertEquals("-2.00374000", GaelFormatter.formatGaelAdaptive(-200_374_000))

    @Test fun `adaptive negative large`() =
        assertEquals("-15${T}000.00", GaelFormatter.formatGaelAdaptive(-1_500_000_000_000))

    // ── formatGaelFull ──

    @Test fun `full 0 sats`() =
        assertEquals("0.00000000", GaelFormatter.formatGaelFull(0))

    @Test fun `full 1 sat`() =
        assertEquals("0.00000001", GaelFormatter.formatGaelFull(1))

    @Test fun `full 0_99999999 GAEL`() =
        assertEquals("0.99999999", GaelFormatter.formatGaelFull(99_999_999))

    @Test fun `full 1_00000000 GAEL`() =
        assertEquals("1.00000000", GaelFormatter.formatGaelFull(100_000_000))

    @Test fun `full 999_99999999 GAEL`() =
        assertEquals("999.99999999", GaelFormatter.formatGaelFull(99_999_999_999))

    @Test fun `full 1000 GAEL keeps 8 decimals with thousands sep`() =
        assertEquals("1${T}000.00000000", GaelFormatter.formatGaelFull(100_000_000_000))

    @Test fun `full 1000_00000001 GAEL preserves all decimals`() =
        assertEquals("1${T}000.00000001", GaelFormatter.formatGaelFull(100_000_000_001))

    @Test fun `full 15000 GAEL`() =
        assertEquals("15${T}000.00000000", GaelFormatter.formatGaelFull(1_500_000_000_000))

    @Test fun `full 12345_67891234 GAEL`() =
        assertEquals("12${T}345.67891234", GaelFormatter.formatGaelFull(1_234_567_891_234))

    @Test fun `full 1000000 GAEL`() =
        assertEquals("1${T}000${T}000.00000000", GaelFormatter.formatGaelFull(100_000_000_000_000))

    @Test fun `full negative small`() =
        assertEquals("-2.00374000", GaelFormatter.formatGaelFull(-200_374_000))

    @Test fun `full negative large`() =
        assertEquals("-15${T}000.00000000", GaelFormatter.formatGaelFull(-1_500_000_000_000))
}
