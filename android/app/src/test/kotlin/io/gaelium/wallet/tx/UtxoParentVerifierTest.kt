package io.gaelium.wallet.tx

import io.gaelium.wallet.electrum.ElectrumException
import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.keys.GaeliumKey
import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import kotlinx.coroutines.runBlocking
import org.bitcoinj.core.Address
import org.bitcoinj.core.Coin
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.core.Transaction
import org.bitcoinj.core.TransactionInput
import org.bitcoinj.core.TransactionOutPoint
import org.bitcoinj.core.TransactionWitness
import org.bitcoinj.core.Utils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Coin values come from their parent transaction, never from
 * the server's list. Fake server = a table txid -> raw hex. All keys are
 * generated on the fly; nothing is broadcast.
 */
class UtxoParentVerifierTest {

    private val params = GaeliumMainNetParams.instance
    private val us: GaeliumKey = GaeliumKeyGenerator.generate(params)
    private val other: GaeliumKey = GaeliumKeyGenerator.generate(params)
    private val recipient: GaeliumKey = GaeliumKeyGenerator.generate(params)

    private val gael = 100_000_000L

    /** Fake server: answers transaction.get from a table, counts calls. */
    private class FakeServer(private val txs: Map<String, String>) : RawTransactionSource {
        val calls = mutableMapOf<String, Int>()
        val failWith = mutableMapOf<String, Exception>()
        val answerFor = mutableMapOf<String, String>() // txid asked -> other hex returned
        override suspend fun rawTransactionHex(txid: String): String {
            calls[txid] = (calls[txid] ?: 0) + 1
            failWith[txid]?.let { throw it }
            answerFor[txid]?.let { return it }
            return txs[txid] ?: throw ElectrumException.ProtocolError(2, "No such transaction")
        }
    }

    private var seed = 1

    /** A valid parent transaction paying [outputs]; optionally with a segwit witness. */
    private fun parent(vararg outputs: Pair<Address, Long>, witness: Boolean = false): Transaction {
        val tx = Transaction(params)
        val prev = Sha256Hash.wrap(String.format("%064x", seed++))
        val input = TransactionInput(params, tx, ByteArray(0), TransactionOutPoint(params, 0, prev))
        tx.addInput(input)
        if (witness) {
            input.witness = TransactionWitness(1).apply { setPush(0, ByteArray(32)) }
        }
        outputs.forEach { (address, value) -> tx.addOutput(Coin.valueOf(value), address) }
        return tx
    }

    private fun hex(tx: Transaction) = Utils.HEX.encode(tx.bitcoinSerialize())

    private fun server(vararg txs: Transaction) = FakeServer(txs.associate { it.txId.toString() to hex(it) })

    private fun utxo(tx: Transaction, pos: Int, announced: Long) =
        Utxo(tx_hash = tx.txId.toString(), tx_pos = pos, height = 100, value = announced)

    private fun verifier(s: RawTransactionSource) = UtxoParentVerifier(s, params)

    private fun build(utxos: List<Utxo>, s: RawTransactionSource, amount: Long) = runBlocking {
        buildVerifiedTransaction(
            utxos = utxos,
            sourceKey = us,
            destinations = listOf(recipient.address to amount),
            verifier = verifier(s),
            builder = TransactionBuilder(params),
        )
    }

    private fun changeValue(tx: Transaction): Long =
        tx.outputs.single { it.scriptPubKey.getToAddress(params) == us.address }.value.value

    private val fee226 = (TransactionBuilder.estimateSize(1, 2) * TransactionBuilder.DEFAULT_FEE_SATS_PER_KB + 999) / 1000

    private fun assertInconsistent(block: () -> Unit): InconsistentServerDataException =
        assertThrows(InconsistentServerDataException::class.java) { block() }

    // ---- 1. THE key test: an under-declared coin ----

    @Test
    fun `under-declared coin - the parent value is used for inputs and change`() {
        val p = parent(us.address to 5 * gael)
        val s = server(p)
        val listed = listOf(utxo(p, 0, announced = 2 * gael)) // server lies: 2 GAEL

        val verified = runBlocking { verifier(s).verifyValues(listed, us.address) }
        assertEquals(5 * gael, verified.single().valueSats)

        val tx = build(listed, s, amount = 1 * gael)
        // Change computed on 5 GAEL: 5 - 1 - fee. On the announced 2 GAEL it
        // would be 2 - 1 - fee, and 3 GAEL would silently go to the miner.
        assertEquals(5 * gael - 1 * gael - fee226, changeValue(tx))

        val naive = TransactionBuilder(params).build(
            inputs = listOf(SpendableUtxo(listed[0].tx_hash, 0, listed[0].value, us)),
            destinations = listOf(recipient.address to 1 * gael),
            changeAddress = us.address,
        )
        assertEquals("Before the fix", 2 * gael - 1 * gael - fee226, changeValue(naive))
    }

    // ---- 2. over-declared coin ----

    @Test
    fun `over-declared coin - the parent value wins`() {
        val p = parent(us.address to 5 * gael)
        val s = server(p)
        val listed = listOf(utxo(p, 0, announced = 9 * gael))

        assertEquals(5 * gael, runBlocking { verifier(s).verifyValues(listed, us.address) }.single().valueSats)
        assertEquals(5 * gael - 1 * gael - fee226, changeValue(build(listed, s, amount = 1 * gael)))
    }

    // ---- 3. a real, valid transaction that is NOT the one asked for ----

    @Test
    fun `a valid parent that is not the requested one is refused`() {
        val asked = parent(us.address to 5 * gael)
        val decoy = parent(us.address to 50 * gael) // valid, pays us, but another txid
        val s = server(asked, decoy)
        s.answerFor[asked.txId.toString()] = hex(decoy)

        val e = assertInconsistent { build(listOf(utxo(asked, 0, 5 * gael)), s, amount = 1 * gael) }
        assertTrue(e.detail, e.detail.contains("hash to"))
        assertEquals(InconsistentServerDataException.USER_MESSAGE, e.message)
    }

    // ---- 4. output index absent ----

    @Test
    fun `an output index absent from the parent is refused`() {
        val p = parent(us.address to 5 * gael, other.address to 1 * gael)
        assertInconsistent { build(listOf(utxo(p, 2, 5 * gael)), server(p), amount = 1 * gael) }
    }

    // ---- 5. output that does not pay us ----

    @Test
    fun `a parent output that does not pay our address is refused`() {
        val p = parent(us.address to 5 * gael, other.address to 7 * gael)
        assertInconsistent { build(listOf(utxo(p, 1, 7 * gael)), server(p), amount = 1 * gael) }
    }

    // ---- 6. network error ----

    @Test
    fun `a network error fetching a parent is reported as is and nothing is built`() {
        val p = parent(us.address to 5 * gael)
        val s = server(p)
        val networkError = ElectrumException.NetworkError("All servers exhausted after 6 attempts")
        s.failWith[p.txId.toString()] = networkError

        val thrown = assertThrows(ElectrumException.NetworkError::class.java) {
            build(listOf(utxo(p, 0, 5 * gael)), s, amount = 1 * gael)
        }
        assertSame("The existing network error, unchanged", networkError, thrown)
    }

    @Test
    fun `a server error for a listed parent is inconsistent data`() {
        val p = parent(us.address to 5 * gael)
        val s = FakeServer(emptyMap()) // listunspent lists it, transaction.get denies it
        assertInconsistent { build(listOf(utxo(p, 0, 5 * gael)), s, amount = 1 * gael) }
    }

    // ---- 7. a parent providing two coins is fetched once ----

    @Test
    fun `a parent providing two coins is fetched only once`() {
        val p = parent(us.address to 5 * gael, us.address to 3 * gael)
        val q = parent(us.address to 2 * gael)
        val s = server(p, q)
        val listed = listOf(utxo(p, 0, 1), utxo(q, 0, 1), utxo(p, 1, 1))

        val verified = runBlocking { verifier(s).verifyValues(listed, us.address) }

        assertEquals(listOf(5 * gael, 2 * gael, 3 * gael), verified.map { it.valueSats })
        assertEquals(1, s.calls[p.txId.toString()])
        assertEquals(1, s.calls[q.txId.toString()])
    }

    // ---- 8. segwit parents ----

    @Test
    fun `a segwit parent is verified with the txid without witness`() {
        val p = parent(us.address to 5 * gael, witness = true)
        assertTrue(p.hasWitnesses())
        assertEquals("segwit marker and flag", "0001", hex(p).substring(8, 12))
        assertNotEquals(p.txId, p.wTxId)

        val verified = runBlocking { verifier(server(p)).verifyValues(listOf(utxo(p, 0, 1)), us.address) }
        assertEquals(5 * gael, verified.single().valueSats)
    }

    @Test
    fun `a real segwit coinbase from the chain is verified`() {
        // Public chain data: coinbase of block 109418, with a segwit witness.
        val txid = "1cc5a172d4f098c85b8e2fb231d86b70069630a6748b0492109694016bd9dcb6"
        val raw = REAL_SEGWIT_COINBASE_109418
        val parsed = Transaction(params, Utils.HEX.decode(raw))
        assertTrue(parsed.isCoinBase && parsed.hasWitnesses())
        assertEquals(txid, parsed.txId.toString())

        // Output 2 pays a P2PKH address (the miner's); verify it as that address.
        val minerAddress = parsed.getOutput(2).scriptPubKey.getToAddress(params)
        val s = FakeServer(mapOf(txid to raw))
        val verified = runBlocking {
            verifier(s).verifyValues(listOf(Utxo(txid, 2, 109418, value = 1)), minerAddress)
        }
        assertEquals(1_000_000_000L, verified.single().valueSats)

        // And for any other address, the same coin is refused.
        assertInconsistent { runBlocking { verifier(s).verifyValues(listOf(Utxo(txid, 2, 109418, 1)), us.address) } }
    }

    // ---- 9. non-regression ----

    @Test
    fun `with honest values the transaction is byte-identical to the one built before the fix`() {
        val p = parent(us.address to 5 * gael, us.address to 3 * gael)
        val q = parent(us.address to 2 * gael)
        val s = server(p, q)
        val listed = listOf(utxo(p, 0, 5 * gael), utxo(q, 0, 2 * gael), utxo(p, 1, 3 * gael))

        val before = TransactionBuilder(params).build(
            inputs = listed.map { SpendableUtxo(it.tx_hash, it.tx_pos, it.value, us) },
            destinations = listOf(recipient.address to 6 * gael),
            changeAddress = us.address,
        )
        val after = build(listed, s, amount = 6 * gael)

        assertEquals(hex(before), hex(after))
        assertEquals(before.txId, after.txId)
    }

    // ---- other malformed answers ----

    @Test
    fun `unreadable parent bytes are refused`() {
        val p = parent(us.address to 5 * gael)
        val s = server(p)
        s.answerFor[p.txId.toString()] = "zz-not-hex"
        assertInconsistent { build(listOf(utxo(p, 0, 5 * gael)), s, amount = 1 * gael) }
    }

    @Test
    fun `a coin listed twice is refused`() {
        val p = parent(us.address to 5 * gael)
        assertInconsistent { build(listOf(utxo(p, 0, 5 * gael), utxo(p, 0, 5 * gael)), server(p), amount = 1 * gael) }
    }

    private companion object {
        const val REAL_SEGWIT_COINBASE_109418 =
            "010000000001010000000000000000000000000000000000000000000000000000000000000000ffffffff1f036aab" +
                "010478f2066b0800000000000010a30c2f627920436f6d6d616e642f00000000030000000000000000266a24aa21" +
                "a9ede2f61c3f71d1defd3fa999dfa36953755c690689799962b48bebd836974e8cf9001edc0c170000001976a914" +
                "4243c1a2eb9f375249c6ecc0fa3a23a7268db40988ac00ca9a3b000000001976a914810cde21c50fb75a92664ac5" +
                "ee981dec32cfa30588ac0120000000000000000000000000000000000000000000000000000000000000000000000000"
    }
}
