package io.gaelium.wallet.tx

import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import org.bitcoinj.core.Transaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure unit tests for TransactionBuilder. No network required.
 *
 * Uses freshly generated Gaelium keys and fake UTXO references. The
 * transactions built here are never broadcast; they just validate that
 * bitcoinj produces a well-formed, roundtrip-parseable signed tx.
 */
class TransactionBuilderTest {

    private val params = GaeliumMainNetParams.instance
    private val builder = TransactionBuilder(params)

    private val fakeTxHash = "a".repeat(64)

    @Test
    fun `simple 1-input 1-destination transaction builds successfully`() {
        val senderKey = GaeliumKeyGenerator.generate(params)
        val recipientKey = GaeliumKeyGenerator.generate(params)
        val changeKey = GaeliumKeyGenerator.generate(params)

        val utxo = SpendableUtxo(
            txHash = fakeTxHash,
            txPos = 0,
            valueSats = 100_000_000L, // 1 GAEL
            key = senderKey,
        )

        val tx = builder.build(
            inputs = listOf(utxo),
            destinations = listOf(recipientKey.address to 50_000_000L),
            changeAddress = changeKey.address,
        )

        println("[unit] tx hex length = ${builder.toHex(tx).length / 2} bytes")
        println("[unit] tx has ${tx.inputs.size} vin, ${tx.outputs.size} vout")

        assertEquals("Should have 1 input", 1, tx.inputs.size)
        assertEquals("Should have 2 outputs (dest + change)", 2, tx.outputs.size)

        val destOut = tx.outputs[0]
        val changeOut = tx.outputs[1]
        assertEquals("Destination amount", 50_000_000L, destOut.value.value)
        // Change = 100_000_000 - 50_000_000 - fee
        val fee = 100_000_000L - destOut.value.value - changeOut.value.value
        println("[unit] fee = $fee sats")
        // At 1 000 000 sat/kB and ~192 byte tx, expected fee ≈ 192 000 sats
        assertTrue("Fee must be positive and reasonable", fee in 100_000L..500_000L)
    }

    @Test
    fun `insufficient input throws IllegalArgumentException`() {
        val senderKey = GaeliumKeyGenerator.generate(params)
        val recipientKey = GaeliumKeyGenerator.generate(params)
        val changeKey = GaeliumKeyGenerator.generate(params)

        val utxo = SpendableUtxo(
            txHash = fakeTxHash,
            txPos = 0,
            valueSats = 1_000L, // way too small
            key = senderKey,
        )

        assertThrows(IllegalArgumentException::class.java) {
            builder.build(
                inputs = listOf(utxo),
                destinations = listOf(recipientKey.address to 50_000_000L),
                changeAddress = changeKey.address,
            )
        }
    }

    @Test
    fun `dust destination throws IllegalArgumentException`() {
        val senderKey = GaeliumKeyGenerator.generate(params)
        val recipientKey = GaeliumKeyGenerator.generate(params)
        val changeKey = GaeliumKeyGenerator.generate(params)

        val utxo = SpendableUtxo(
            txHash = fakeTxHash,
            txPos = 0,
            valueSats = 100_000_000L,
            key = senderKey,
        )

        // 100 sats is well below dust threshold 546.
        assertThrows(IllegalArgumentException::class.java) {
            builder.build(
                inputs = listOf(utxo),
                destinations = listOf(recipientKey.address to 100L),
                changeAddress = changeKey.address,
            )
        }
    }

    @Test
    fun `signed tx can be parsed back by bitcoinj`() {
        val senderKey = GaeliumKeyGenerator.generate(params)
        val recipientKey = GaeliumKeyGenerator.generate(params)
        val changeKey = GaeliumKeyGenerator.generate(params)

        val utxo = SpendableUtxo(
            txHash = fakeTxHash,
            txPos = 0,
            valueSats = 100_000_000L,
            key = senderKey,
        )

        val tx = builder.build(
            inputs = listOf(utxo),
            destinations = listOf(recipientKey.address to 30_000_000L),
            changeAddress = changeKey.address,
        )

        val hex = builder.toHex(tx)
        val bytes = org.bitcoinj.core.Utils.HEX.decode(hex)

        val reparsed = Transaction(params, bytes)
        assertEquals("Roundtrip preserves txid", tx.txId, reparsed.txId)
        assertEquals("Roundtrip preserves input count", 1, reparsed.inputs.size)
        assertEquals("Roundtrip preserves output count", 2, reparsed.outputs.size)

        // Each input must have a non-empty scriptSig (proof of signing).
        reparsed.inputs.forEach { input ->
            assertNotNull("Input scriptSig must exist", input.scriptSig)
            assertTrue(
                "Input scriptSig must be non-empty (signed)",
                input.scriptSig.chunks.isNotEmpty(),
            )
        }
    }

    @Test
    fun `multiple inputs are all signed`() {
        val senderKey1 = GaeliumKeyGenerator.generate(params)
        val senderKey2 = GaeliumKeyGenerator.generate(params)
        val recipientKey = GaeliumKeyGenerator.generate(params)
        val changeKey = GaeliumKeyGenerator.generate(params)

        val utxos = listOf(
            SpendableUtxo(fakeTxHash, 0, 50_000_000L, senderKey1),
            SpendableUtxo(fakeTxHash, 1, 50_000_000L, senderKey2),
        )

        val tx = builder.build(
            inputs = utxos,
            destinations = listOf(recipientKey.address to 80_000_000L),
            changeAddress = changeKey.address,
        )

        assertEquals("Should have 2 inputs", 2, tx.inputs.size)
        // Both inputs must be signed.
        tx.inputs.forEach { input ->
            assertTrue(
                "Every input must have a scriptSig",
                input.scriptSig.chunks.isNotEmpty(),
            )
        }
    }

    @Test
    fun `estimateSize matches expected P2PKH sizes`() {
        // Well-known Bitcoin P2PKH sizes:
        // 1-in 1-out ~192 bytes, 1-in 2-out ~226 bytes, 2-in 2-out ~374 bytes
        assertEquals(192, TransactionBuilder.estimateSize(1, 1))
        assertEquals(226, TransactionBuilder.estimateSize(1, 2))
        assertEquals(374, TransactionBuilder.estimateSize(2, 2))
    }
}
