package io.gaelium.wallet.tx

import io.gaelium.wallet.electrum.AppNetwork
import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.network.pool.ServerPool
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.bitcoinj.core.Address
import org.bitcoinj.core.Transaction
import org.bitcoinj.core.Utils
import org.bitcoinj.script.Script
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Real-conditions check of the parent verification, READ ONLY: public
 * servers through the application's pinned TLS path, public data only.
 * No key, no signature, no broadcast.
 *
 * Opt-in, like ElectrumClientIntegrationTest: GAELIUM_ELECTRUM_IT=1.
 */
class UtxoVerificationIntegrationTest {

    @Before
    fun requireOptIn() {
        assumeTrue(
            "Integration tests skipped: set GAELIUM_ELECTRUM_IT=1 to run them",
            System.getenv("GAELIUM_ELECTRUM_IT") == "1",
        )
    }

    private val params = GaeliumMainNetParams.instance

    private val client = ElectrumClient(
        serverPool = ServerPool(
            AppNetwork.servers
        ),
        connectionFactory = AppNetwork.connectionFactory(),
    )

    private val verifier = UtxoParentVerifier(RawTransactionSource { client.getTransactionHex(it) }, params)

    @Test
    fun `treasury coins verified against their parents add up to the announced balance`() = runBlocking {
        val treasury = Address.fromString(params, "GYJTXKSe2b5eVgY9xQZdXBR83xHpXtMrnj")
        val utxos = client.listUnspentForAddress(treasury.toString(), params)
        val verified = verifier.verifyValues(utxos, treasury)
        val balance = client.getBalanceForAddress(treasury.toString(), params)

        utxos.zip(verified).forEach { (u, v) ->
            println("[parent-check] ${u.tx_hash}:${u.tx_pos} announced=${u.value} verified=${v.valueSats}")
        }
        println("[parent-check] verified sum=${verified.sumOf { it.valueSats }} confirmed balance=${balance.confirmed}")
        assertTrue(verified.isNotEmpty())
        assertEquals(balance.confirmed, verified.sumOf { it.valueSats })
    }

    @Test
    fun `a coin straight from a real segwit coinbase is verified`() = runBlocking {
        val height = 109418
        val txid = client.call(
            "blockchain.transaction.id_from_pos",
            buildJsonArray {
                add(JsonPrimitive(height))
                add(JsonPrimitive(0))
            },
        ).jsonPrimitive.content
        val parent = Transaction(params, Utils.HEX.decode(client.getTransactionHex(txid)))
        assertTrue("coinbase", parent.isCoinBase)
        println("[parent-check] coinbase $height txid=$txid hasWitnesses=${parent.hasWitnesses()} wtxid=${parent.wTxId}")

        val pos = parent.outputs.indexOfFirst {
            it.value.value > 0 && it.scriptPubKey.scriptType == Script.ScriptType.P2PKH
        }
        val miner = parent.getOutput(pos.toLong()).scriptPubKey.getToAddress(params)
        val verified = verifier.verifyValues(listOf(Utxo(txid, pos, height.toLong(), value = 1)), miner)
        println("[parent-check] coinbase output $pos to $miner verified=${verified.single().valueSats} (announced 1)")
        assertEquals(parent.getOutput(pos.toLong()).value.value, verified.single().valueSats)
    }

    @Test
    fun `treasury coins are sorted into categories and a small payment picks one coin`() = runBlocking {
        // Coin selection, read only: categories and selection, no signature, no broadcast.
        val treasury = "GYJTXKSe2b5eVgY9xQZdXBR83xHpXtMrnj"
        val counting = CachingRawTransactionSource(RawTransactionSource { client.getTransactionHex(it) })
        val scanner = CoinScanner(
            UtxoSource { client.listUnspentForAddress(it, params) },
            TipHeightSource { client.getBlockchainHeaders().height },
            counting,
            params,
        )
        val summary = scanner.scan(treasury)
        println("[coin-selection] available=${summary.spendableSats} (${summary.spendable.size} coins) " +
            "pending=${summary.pendingSats} maturing=${summary.maturingSats} parents fetched=${counting.fetches}")

        val largest = summary.spendable.maxOf { it.value }
        val amount = 100_000_000L // 1 GAEL, below the largest coin
        assertTrue(amount < largest)
        val selection = CoinSelector.selectForAmount(summary.spendable, amount) as CoinSelection.Selected
        println("[coin-selection] 1 GAEL -> ${selection.coins.size} coin: ${selection.coins.single().tx_hash}:" +
            "${selection.coins.single().tx_pos} value=${selection.coins.single().value} fee=${selection.estimatedFeeSats}")
        assertEquals(1, selection.coins.size)
        assertEquals(largest, selection.coins.single().value)
        assertEquals(0, counting.fetches) // old coins: no parent fetched for the categories
    }
}
