package io.gaelium.wallet.electrum

import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.pool.ServerPoolPersistence
import io.gaelium.wallet.network.tls.ServerFingerprint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.net.Socket

class ElectrumClientRetryTest {

    private class InMemoryPersistence(private var index: Int? = null) : ServerPoolPersistence {
        override fun getPrimaryIndex(): Int? = index
        override fun setPrimaryIndex(index: Int) { this.index = index }
    }

    private val testServers = listOf(
        ServerFingerprint("host0", 50002, ByteArray(32) { 0 }),
        ServerFingerprint("host1", 50002, ByteArray(32) { 1 }),
        ServerFingerprint("host2", 50002, ByteArray(32) { 2 }),
    )

    /**
     * ConnectionFactory that records connect attempts and either
     * succeeds or throws IOException based on configuration.
     */
    private class MockConnectionFactory(
        private val failCount: Int = 0,
    ) : ConnectionFactory {
        val attempts = mutableListOf<ServerFingerprint>()
        private var callCount = 0

        override fun connect(server: ServerFingerprint): Socket {
            attempts.add(server)
            callCount++
            if (callCount <= failCount) {
                throw IOException("Mock connection failure #$callCount")
            }
            return Socket() // unconnected socket — sufficient for test
        }
    }

    @Test
    fun `connects on first try when server is available`() {
        val pool = ServerPool(testServers, InMemoryPersistence(index = 0))
        val factory = MockConnectionFactory(failCount = 0)
        val client = ElectrumClient(pool, factory)

        val socket = client.connectWithRetry()
        assertNotNull(socket)
        assertEquals(1, factory.attempts.size)
        assertEquals("host0", factory.attempts[0].host)
    }

    @Test
    fun `retries once on same server then succeeds`() {
        val pool = ServerPool(testServers, InMemoryPersistence(index = 0))
        val factory = MockConnectionFactory(failCount = 1)
        val client = ElectrumClient(pool, factory)

        val socket = client.connectWithRetry()
        assertNotNull(socket)
        assertEquals(2, factory.attempts.size)
        // Both attempts on same server
        assertEquals("host0", factory.attempts[0].host)
        assertEquals("host0", factory.attempts[1].host)
    }

    @Test
    fun `fails over to next server after 2 consecutive failures`() {
        val pool = ServerPool(testServers, InMemoryPersistence(index = 0))
        val factory = MockConnectionFactory(failCount = 2)
        val client = ElectrumClient(pool, factory)

        val socket = client.connectWithRetry()
        assertNotNull(socket)
        assertEquals(3, factory.attempts.size)
        // 2 attempts on host0, then failover to host1
        assertEquals("host0", factory.attempts[0].host)
        assertEquals("host0", factory.attempts[1].host)
        assertEquals("host1", factory.attempts[2].host)
    }

    @Test
    fun `fails over through multiple servers`() {
        val pool = ServerPool(testServers, InMemoryPersistence(index = 0))
        // Fail 4 times: host0 x2, host1 x2, then succeed on host2
        val factory = MockConnectionFactory(failCount = 4)
        val client = ElectrumClient(pool, factory)

        val socket = client.connectWithRetry()
        assertNotNull(socket)
        assertEquals(5, factory.attempts.size)
        assertEquals("host0", factory.attempts[0].host)
        assertEquals("host0", factory.attempts[1].host)
        assertEquals("host1", factory.attempts[2].host)
        assertEquals("host1", factory.attempts[3].host)
        assertEquals("host2", factory.attempts[4].host)
    }

    @Test
    fun `throws when all servers exhausted`() {
        val pool = ServerPool(testServers, InMemoryPersistence(index = 0))
        val factory = MockConnectionFactory(failCount = 999)
        val client = ElectrumClient(pool, factory)

        val ex = assertThrows(ElectrumException.NetworkError::class.java) {
            client.connectWithRetry()
        }
        assertNotNull(ex.message)
        // Should have tried up to 6 times (3 servers × 2 retries)
        assertEquals(6, factory.attempts.size)
    }

    @Test
    fun `custom retries per server and max attempts`() {
        val pool = ServerPool(testServers, InMemoryPersistence(index = 0))
        val factory = MockConnectionFactory(failCount = 999)
        val client = ElectrumClient(
            pool, factory,
            retriesPerServer = 3,
            maxTotalAttempts = 9,
        )

        assertThrows(ElectrumException.NetworkError::class.java) {
            client.connectWithRetry()
        }
        assertEquals(9, factory.attempts.size)
    }
}
