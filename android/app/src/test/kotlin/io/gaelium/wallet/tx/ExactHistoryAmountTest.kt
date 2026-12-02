package io.gaelium.wallet.tx

import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumSubscriptionClient
import io.gaelium.wallet.electrum.MockClientTransport
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.tls.ServerFingerprint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * History amounts are exact to the satoshi (no double).
 * (The transaction cache tests went away with the cache.)
 */
class ExactHistoryAmountTest {

    private val ours = "GaK1B2C3D4E5F6G7H8I9J0"
    private val other = "GbX9Y8Z7W6V5U4T3S2R1Q0"
    private val txid = "a".repeat(64)

    /** 0.29 GAEL: 0.29 * 1e8 in double is 28999999.999999996, truncated to 28 999 999. */
    private fun historyOf(valueText: String): TxSummary = runBlocking {
        val verbose = """{"txid":"$txid","vin":[{"txid":"${"c".repeat(64)}","vout":0,"scriptSig":{"asm":"sig 02ab","hex":"00"}}],
            "vout":[{"value":$valueText,"n":0,"scriptPubKey":{"addresses":["$ours"]}},
                    {"value":1.0,"n":1,"scriptPubKey":{"addresses":["$other"]}}],
            "confirmations":5,"time":1700000000}""".replace("\n", " ")
        val transport = MockClientTransport()
        transport.onRequest { obj ->
            val id = obj["id"]!!.jsonPrimitive.content
            when (obj["method"]!!.jsonPrimitive.content) {
                "blockchain.scripthash.get_history" -> """{"jsonrpc":"2.0","id":$id,"result":[{"tx_hash":"$txid","height":100}]}"""
                "blockchain.transaction.get" ->
                    if (obj["params"]!!.jsonArray[0].jsonPrimitive.content == txid) """{"jsonrpc":"2.0","id":$id,"result":$verbose}""" else null
                else -> null
            }
        }
        val client = ElectrumSubscriptionClient(
            serverPool = ServerPool(listOf(ServerFingerprint("stub", 50002, ByteArray(32)))),
            connectionFactory = object : ConnectionFactory {
                override fun connect(server: ServerFingerprint) = throw java.io.IOException("no network")
            },
            requestTimeoutMs = 5000,
            autoReconnect = false,
            transportFactory = { transport },
        )
        client.start(this)
        client.connected.first { it }
        try {
            TransactionHistoryService(client).fetchHistory("x".repeat(64), ours, 10, 0).transactions.single()
        } finally {
            client.disconnect()
        }
    }

    @Test
    fun `an amount that a double gets wrong is exact to the satoshi`() {
        val tx = historyOf("0.29")
        assertEquals(TxDirection.Received, tx.direction)
        assertEquals(29_000_000L, tx.netAmountSats)
        // What earlier versions showed:
        assertEquals(28_999_999L, (0.29 * 100_000_000).toLong())
    }

    @Test
    fun `a long sweep of amounts is exact, read from the text of the number`() {
        var wrongBefore = 0
        for (sats in 1L..20_000L step 7) {
            val text = java.math.BigDecimal.valueOf(sats * 1_000L + 1).movePointLeft(8).toPlainString()
            val exact = sats * 1_000L + 1
            assertEquals(text, exact, Amounts.serverGaelToSats(text))
            if ((text.toDouble() * 100_000_000).toLong() != exact) wrongBefore++
        }
        println("[history-amount] exact sweep: former double formula wrong on $wrongBefore of ${(1..20_000 step 7).count()} amounts")
    }
}
