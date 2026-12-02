package io.gaelium.wallet.tx

import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import kotlinx.coroutines.runBlocking
import org.bitcoinj.core.Coin
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.core.Transaction
import org.bitcoinj.core.TransactionInput
import org.bitcoinj.core.TransactionOutPoint
import org.bitcoinj.core.Utils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * "Mining reward or not" is remembered durably per txid,
 * ONLY after the parent check (recomputed txid == txid asked for).
 * Keys generated on the fly, fake server: nothing leaves the machine.
 */
class CoinbaseMemoryTest {

    @get:Rule val tmp = TemporaryFolder()

    private val params = GaeliumMainNetParams.instance
    private val us = GaeliumKeyGenerator.generate(params)
    private val tip = 10_000L
    private val parents = HashMap<String, String>()
    private val fetched = mutableListOf<String>()
    private var listed: List<Utxo> = emptyList()
    private var seed = 1

    private fun parent(coinbase: Boolean, value: Long): Transaction {
        val tx = Transaction(params)
        tx.addInput(
            if (coinbase) {
                TransactionInput(params, tx, byteArrayOf(0x02, seed++.toByte(), 0x01),
                    TransactionOutPoint(params, 0xFFFFFFFFL, Sha256Hash.ZERO_HASH))
            } else {
                TransactionInput(params, tx, ByteArray(0),
                    TransactionOutPoint(params, 0, Sha256Hash.wrap(String.format("%064x", seed++))))
            },
        )
        tx.addOutput(Coin.valueOf(value), us.address)
        return tx
    }

    /** A recent coin (10 confirmations): its parent must be known to sort it. */
    private fun recentCoin(tx: Transaction): Utxo {
        parents[tx.txId.toString()] = Utils.HEX.encode(tx.bitcoinSerialize())
        return Utxo(tx.txId.toString(), 0, tip - 9, tx.getOutput(0).value.value)
    }

    private val source = RawTransactionSource { txid ->
        fetched += txid
        parents[txid] ?: error("unknown parent")
    }

    private val file get() = File(tmp.root, "cache/${FileCoinbaseMemory.FILE_NAME}")

    /** A fresh scanner and a fresh memory on the same file: as after an app restart. */
    private fun scan(): CoinSummary = runBlocking {
        CoinScanner(UtxoSource { listed }, TipHeightSource { tip }, source, params, FileCoinbaseMemory(file))
            .scan(us.address.toString())
    }

    @Test
    fun `a verified txid is remembered, and the next refresh makes no network call for it`() {
        val reward = parent(coinbase = true, value = 50 * 100_000_000L)
        val payment = parent(coinbase = false, value = 3 * 100_000_000L)
        listed = listOf(recentCoin(reward), recentCoin(payment))

        val first = scan()
        assertEquals(2, fetched.size)
        assertEquals(50 * 100_000_000L, first.maturingSats)
        assertEquals(3 * 100_000_000L, first.spendableSats)

        fetched.clear()
        val second = scan()
        assertEquals("no parent fetched on the next refresh", emptyList<String>(), fetched)
        assertEquals(first.maturingSats, second.maturingSats)
        assertEquals(first.spendableSats, second.spendableSats)
    }

    @Test
    fun `only the txid and the yes or no answer are stored, never an amount`() {
        val reward = parent(coinbase = true, value = 777_777L)
        listed = listOf(recentCoin(reward))
        scan()
        val lines = file.readLines()
        assertEquals(listOf("${reward.txId} c"), lines)
        assertFalse(file.readText().contains("777777"))
    }

    @Test
    fun `a parent whose txid does not match is NEVER remembered`() {
        val asked = parent(coinbase = true, value = 1_000L)
        val other = parent(coinbase = false, value = 2_000L)
        listed = listOf(recentCoin(asked))
        // The server answers with the bytes of ANOTHER transaction.
        parents[asked.txId.toString()] = Utils.HEX.encode(other.bitcoinSerialize())
        try {
            scan()
            fail("a mismatching parent must be refused")
        } catch (_: InconsistentServerDataException) {
        }
        assertNull(FileCoinbaseMemory(file).isCoinbase(asked.txId.toString()))
        assertNull(FileCoinbaseMemory(file).isCoinbase(other.txId.toString()))
        assertTrue(!file.exists() || file.readText().isEmpty())

        // Once the server answers correctly, the verified answer is stored.
        parents[asked.txId.toString()] = Utils.HEX.encode(asked.bitcoinSerialize())
        assertEquals(1_000L, scan().maturingSats)
        assertEquals(true, FileCoinbaseMemory(file).isCoinbase(asked.txId.toString()))
    }

    @Test
    fun `clearing the cache breaks nothing, and damaged lines are ignored`() {
        val reward = parent(coinbase = true, value = 5_000L)
        listed = listOf(recentCoin(reward))
        scan()
        file.delete()
        fetched.clear()
        assertEquals(5_000L, scan().maturingSats)
        assertEquals(1, fetched.size) // fetched and verified again

        file.writeText("garbage\n${"z".repeat(64)} c\n${reward.txId} x\n")
        fetched.clear()
        assertEquals(5_000L, scan().maturingSats)
        assertEquals(1, fetched.size)
    }

    @Test
    fun `old coins never touch the memory or the network`() {
        val old = parent(coinbase = true, value = 9_000L)
        parents[old.txId.toString()] = Utils.HEX.encode(old.bitcoinSerialize())
        listed = listOf(Utxo(old.txId.toString(), 0, tip - 200, 9_000L))
        assertEquals(9_000L, scan().spendableSats)
        assertTrue(fetched.isEmpty())
        assertFalse(file.exists())
    }
}
