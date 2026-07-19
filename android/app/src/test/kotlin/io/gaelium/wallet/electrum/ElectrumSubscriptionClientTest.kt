package io.gaelium.wallet.electrum

import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.pool.ServerPoolPersistence
import io.gaelium.wallet.network.tls.ServerFingerprint
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class ElectrumSubscriptionClientTest {

    private class InMemoryPersistence(private var index: Int? = 0) : ServerPoolPersistence {
        override fun getPrimaryIndex(): Int? = index
        override fun setPrimaryIndex(index: Int) { this.index = index }
    }

    private val stubServer = ServerFingerprint("stub", 50002, ByteArray(32))

    private fun stubPool() = ServerPool(listOf(stubServer), InMemoryPersistence())

    /** Stub ConnectionFactory (not used when transportFactory is provided). */
    private val stubFactory = object : ConnectionFactory {
        override fun connect(server: ServerFingerprint) = throw IOException("stub")
    }

    private fun mockTransportWithSubscribeResponse(): MockClientTransport {
        val transport = MockClientTransport()
        transport.onRequest { obj ->
            val method = obj["method"]?.jsonPrimitive?.content
            val id = obj["id"]?.jsonPrimitive?.content?.toLong()
            if (method == "blockchain.scripthash.subscribe" && id != null) {
                """{"jsonrpc":"2.0","id":$id,"result":"status_abc123"}"""
            } else null
        }
        return transport
    }

    @Test
    fun `subscribe returns status hash`() = runBlocking {
        val transport = mockTransportWithSubscribeResponse()
        val client = ElectrumSubscriptionClient(
            serverPool = stubPool(),
            connectionFactory = stubFactory,
            requestTimeoutMs = 2000,
            autoReconnect = false,
            transportFactory = { _ -> transport },
        )

        client.start(this)
        client.connected.first { it }

        val status = client.watchScripthash("a".repeat(64))
        assertEquals("status_abc123", status)

        client.disconnect()
    }

    @Test
    fun `notification push triggers emission on notifications flow`() = runBlocking {
        val transport = mockTransportWithSubscribeResponse()
        val scripthash = "b".repeat(64)
        val client = ElectrumSubscriptionClient(
            serverPool = stubPool(),
            connectionFactory = stubFactory,
            requestTimeoutMs = 2000,
            autoReconnect = false,
            transportFactory = { _ -> transport },
        )

        client.start(this)
        client.connected.first { it }
        client.watchScripthash(scripthash)

        // Start collecting BEFORE enqueueing to avoid race
        val notificationDeferred = async {
            withTimeout(2000) {
                client.notifications.first()
            }
        }

        // Give the collector time to subscribe
        delay(50)

        // Server pushes a notification
        transport.enqueue(
            """{"jsonrpc":"2.0","method":"blockchain.scripthash.subscribe","params":["$scripthash","new_status_xyz"]}"""
        )

        val notification = notificationDeferred.await()
        assertEquals(scripthash, notification.scripthash)
        assertEquals("new_status_xyz", notification.status)

        client.disconnect()
    }

    @Test
    fun `response is routed to correct deferred, not emitted as notification`() = runBlocking {
        val transport = MockClientTransport()
        transport.onRequest { obj ->
            val method = obj["method"]?.jsonPrimitive?.content
            val id = obj["id"]?.jsonPrimitive?.content?.toLong()
            if (method == "blockchain.scripthash.get_balance" && id != null) {
                """{"jsonrpc":"2.0","id":$id,"result":{"confirmed":1000000,"unconfirmed":0}}"""
            } else null
        }

        val client = ElectrumSubscriptionClient(
            serverPool = stubPool(),
            connectionFactory = stubFactory,
            requestTimeoutMs = 2000,
            autoReconnect = false,
            transportFactory = { _ -> transport },
        )

        client.start(this)
        client.connected.first { it }

        var notificationFired = false
        val collectJob = launch {
            client.notifications.collect { notificationFired = true }
        }
        // Give the collector time to subscribe
        delay(50)

        val result = client.request(
            "blockchain.scripthash.get_balance",
            buildJsonArray { add(JsonPrimitive("c".repeat(64))) },
        )

        val confirmed = result.jsonObject["confirmed"]?.jsonPrimitive?.content?.toLong()
        assertEquals(1_000_000L, confirmed)
        // Give a moment to verify no notification arrives
        delay(100)
        assertTrue("Response should not trigger notification", !notificationFired)

        collectJob.cancel()
        client.disconnect()
    }

    @Test
    fun `reconnect after IOException retries with backoff`() = runBlocking {
        val connectAttempt = AtomicInteger(0)
        val client = ElectrumSubscriptionClient(
            serverPool = stubPool(),
            connectionFactory = stubFactory,
            requestTimeoutMs = 2000,
            autoReconnect = true,
            initialBackoffMs = 50,
            maxBackoffMs = 200,
            transportFactory = { _ ->
                val attempt = connectAttempt.incrementAndGet()
                if (attempt == 1) throw IOException("Mock connect failure")
                MockClientTransport()
            },
        )

        client.start(this)

        withTimeout(5000) {
            client.connected.first { it }
        }

        assertTrue("Should have attempted at least 2 connects", connectAttempt.get() >= 2)

        client.disconnect()
    }

    @Test
    fun `request without response times out`() = runBlocking {
        val transport = MockClientTransport()
        val client = ElectrumSubscriptionClient(
            serverPool = stubPool(),
            connectionFactory = stubFactory,
            requestTimeoutMs = 200,
            autoReconnect = false,
            transportFactory = { _ -> transport },
        )

        client.start(this)
        client.connected.first { it }

        var timedOut = false
        try {
            client.request(
                "blockchain.scripthash.get_balance",
                buildJsonArray { add(JsonPrimitive("d".repeat(64))) },
            )
        } catch (_: TimeoutCancellationException) {
            timedOut = true
        }

        assertTrue("Request should have timed out", timedOut)

        client.disconnect()
    }
}
