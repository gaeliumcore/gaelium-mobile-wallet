package io.gaelium.wallet.tx

import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumSubscriptionClient
import io.gaelium.wallet.electrum.MockClientTransport
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.pool.ServerPoolPersistence
import io.gaelium.wallet.network.tls.ServerFingerprint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransactionHistoryServiceTest {

    private val ourAddress = "GaK1B2C3D4E5F6G7H8I9J0"
    private val otherAddress = "GbX9Y8Z7W6V5U4T3S2R1Q0"
    private val txidReceived = "a".repeat(64)
    private val txidSent = "b".repeat(64)
    private val txidParent = "c".repeat(64)

    private fun verboseReceived() = """{
        "txid":"$txidReceived",
        "vin":[{"txid":"$txidParent","vout":0,"scriptSig":{"asm":"3045sig 02abcdef","hex":"00"}}],
        "vout":[
            {"value":5.0,"n":0,"scriptPubKey":{"addresses":["$ourAddress"],"type":"pubkeyhash"}},
            {"value":3.0,"n":1,"scriptPubKey":{"addresses":["$otherAddress"],"type":"pubkeyhash"}}
        ],
        "confirmations":50,"time":1700000000,"blocktime":1700000000
    }""".trimIndent()

    private fun verboseSent() = """{
        "txid":"$txidSent",
        "vin":[{"txid":"$txidReceived","vout":0,"scriptSig":{"asm":"3045sig 02abcdef","hex":"00"}}],
        "vout":[
            {"value":2.0,"n":0,"scriptPubKey":{"addresses":["$otherAddress"],"type":"pubkeyhash"}},
            {"value":2.999,"n":1,"scriptPubKey":{"addresses":["$ourAddress"],"type":"pubkeyhash"}}
        ],
        "confirmations":49,"time":1700001000,"blocktime":1700001000
    }""".trimIndent()

    private fun buildMockTransport(): MockClientTransport {
        val transport = MockClientTransport()
        transport.onRequest { obj ->
            val method = obj["method"]?.jsonPrimitive?.content
            val id = obj["id"]?.jsonPrimitive?.content?.toLong()
            val params = obj["params"]?.jsonArray

            when (method) {
                "blockchain.scripthash.get_history" -> {
                    """{"jsonrpc":"2.0","id":$id,"result":[
                        {"tx_hash":"$txidReceived","height":100},
                        {"tx_hash":"$txidSent","height":101}
                    ]}"""
                }

                "blockchain.transaction.get" -> {
                    val txHash = params?.get(0)?.jsonPrimitive?.content
                    when (txHash) {
                        txidReceived -> """{"jsonrpc":"2.0","id":$id,"result":${verboseReceived()}}"""
                        txidSent -> """{"jsonrpc":"2.0","id":$id,"result":${verboseSent()}}"""
                        else -> null
                    }
                }

                else -> null
            }
        }
        return transport
    }

    private fun stubPool() = ServerPool(
        listOf(ServerFingerprint("stub", 50002, ByteArray(32))),
        object : ServerPoolPersistence {
            private var idx: Int? = 0
            override fun getPrimaryIndex(): Int? = idx
            override fun setPrimaryIndex(index: Int) { idx = index }
        },
    )

    private val stubFactory = object : ConnectionFactory {
        override fun connect(server: ServerFingerprint) = throw java.io.IOException("stub")
    }

    private fun createClient(transport: MockClientTransport): ElectrumSubscriptionClient {
        return ElectrumSubscriptionClient(
            serverPool = stubPool(),
            connectionFactory = stubFactory,
            requestTimeoutMs = 5000,
            autoReconnect = false,
            transportFactory = { _ -> transport },
        )
    }

    @Test
    fun `fetchHistory returns transactions sorted by recency`() = runBlocking {
        val transport = buildMockTransport()
        val client = createClient(transport)
        client.start(this)
        client.connected.first { it }

        val service = TransactionHistoryService(client)
        val page = service.fetchHistory("x".repeat(64), ourAddress, 10, 0)

        assertEquals(2, page.transactions.size)
        assertEquals(2, page.totalCount)
        // Height 101 (more recent) comes first
        assertEquals(txidSent, page.transactions[0].txid)
        assertEquals(txidReceived, page.transactions[1].txid)

        client.disconnect()
    }

    @Test
    fun `fetchHistory respects offset and limit`() = runBlocking {
        val transport = buildMockTransport()
        val client = createClient(transport)
        client.start(this)
        client.connected.first { it }

        val service = TransactionHistoryService(client)

        val page1 = service.fetchHistory("x".repeat(64), ourAddress, 1, 0)
        assertEquals(1, page1.transactions.size)
        assertEquals(txidSent, page1.transactions[0].txid)

        val page2 = service.fetchHistory("x".repeat(64), ourAddress, 1, 1)
        assertEquals(1, page2.transactions.size)
        assertEquals(txidReceived, page2.transactions[0].txid)

        val page3 = service.fetchHistory("x".repeat(64), ourAddress, 10, 5)
        assertTrue(page3.transactions.isEmpty())

        client.disconnect()
    }

    @Test
    fun `received tx has positive net amount`() = runBlocking {
        val transport = buildMockTransport()
        val client = createClient(transport)
        client.start(this)
        client.connected.first { it }

        val service = TransactionHistoryService(client)
        val page = service.fetchHistory("x".repeat(64), ourAddress, 10, 0)

        val rx = page.transactions.first { it.txid == txidReceived }
        assertEquals(TxDirection.Received, rx.direction)
        assertEquals(500_000_000L, rx.netAmountSats)
        assertEquals(50, rx.confirmations)
        assertEquals(100, rx.blockHeight)

        client.disconnect()
    }

    @Test
    fun `totalCount reflects full history regardless of limit`() = runBlocking {
        val transport = buildMockTransport()
        val client = createClient(transport)
        client.start(this)
        client.connected.first { it }

        val service = TransactionHistoryService(client)
        val page = service.fetchHistory("x".repeat(64), ourAddress, 1, 0)

        assertEquals(1, page.transactions.size)
        assertEquals(2, page.totalCount)

        client.disconnect()
    }

    @Test
    fun `timestamp is extracted from verbose tx`() = runBlocking {
        val transport = buildMockTransport()
        val client = createClient(transport)
        client.start(this)
        client.connected.first { it }

        val service = TransactionHistoryService(client)
        val page = service.fetchHistory("x".repeat(64), ourAddress, 10, 0)

        val rx = page.transactions.first { it.txid == txidReceived }
        assertEquals(1_700_000_000L, rx.timestamp)

        client.disconnect()
    }
}
