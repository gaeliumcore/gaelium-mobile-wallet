package io.gaelium.wallet.network.pool

import io.gaelium.wallet.network.tls.ServerFingerprint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Session-ordered pool. Formerly the primary was drawn at
 * random on first launch and persisted forever; the tests of that
 * behaviour were replaced by the ranking tests below. The failover tests
 * are kept with the same expectations in list order.
 */
class ServerPoolTest {

    private val testServers = listOf(
        ServerFingerprint("host0", 50002, ByteArray(32) { 0 }),
        ServerFingerprint("host1", 50002, ByteArray(32) { 1 }),
        ServerFingerprint("host2", 50002, ByteArray(32) { 2 }),
    )

    @Test
    fun `without a ranking the order is the list order, the same at every launch`() {
        repeat(5) {
            val pool = ServerPool(testServers)
            assertEquals(0, pool.primaryIndex)
            assertEquals(testServers, pool.sessionOrder())
        }
    }

    @Test
    fun `currentServer returns primaryServer by default`() {
        val pool = ServerPool(testServers)
        assertEquals(pool.primaryServer, pool.currentServer())
    }

    @Test
    fun `markFailure moves to next server`() {
        val pool = ServerPool(testServers)
        assertEquals(testServers[1], pool.markFailure())
        assertEquals(1, pool.currentIndex)
    }

    @Test
    fun `markFailure wraps around`() {
        val pool = ServerPool(testServers)
        pool.applyRanking(listOf(2))
        assertEquals(testServers[0], pool.markFailure()) // 2 -> 0 (then 1)
    }

    @Test
    fun `markFailure returns null when all servers exhausted`() {
        val pool = ServerPool(testServers)
        assertEquals(testServers[1], pool.markFailure())
        assertEquals(testServers[2], pool.markFailure())
        assertNull(pool.markFailure())
    }

    @Test
    fun `resetToPrimary restores primary after failover`() {
        val pool = ServerPool(testServers)
        pool.markFailure()
        pool.markFailure()
        assertTrue(pool.failoverActive)
        pool.resetToPrimary()
        assertEquals(0, pool.currentIndex)
        assertFalse(pool.failoverActive)
        assertEquals(testServers[0], pool.currentServer())
    }

    @Test
    fun `failoverActive is false initially and true after markFailure`() {
        val pool = ServerPool(testServers)
        assertFalse(pool.failoverActive)
        pool.markFailure()
        assertTrue(pool.failoverActive)
    }

    @Test
    fun `resetToPrimary allows new failover cycle`() {
        val pool = ServerPool(testServers)
        pool.markFailure()
        pool.markFailure()
        assertNull(pool.markFailure())
        pool.resetToPrimary()
        assertEquals(0, pool.currentIndex)
        assertEquals(testServers[1], pool.markFailure())
    }

    // ---- ranking ----

    @Test
    fun `the fastest becomes primary and the backups follow the speed order`() {
        val pool = ServerPool(testServers)
        pool.applyRanking(listOf(2, 0, 1))
        assertEquals(2, pool.primaryIndex)
        assertEquals(testServers[2], pool.currentServer())
        assertEquals(testServers[0], pool.markFailure())
        assertEquals(testServers[1], pool.markFailure())
        assertNull(pool.markFailure())
    }

    @Test
    fun `silent servers come last, in list order`() {
        val pool = ServerPool(testServers)
        pool.applyRanking(listOf(1))
        assertEquals(listOf(testServers[1], testServers[0], testServers[2]), pool.sessionOrder())
    }

    @Test
    fun `an empty ranking (no server answered) changes nothing`() {
        val pool = ServerPool(testServers)
        pool.markFailure()
        pool.applyRanking(emptyList())
        assertEquals(testServers, pool.sessionOrder())
        assertEquals(1, pool.currentIndex) // failover state untouched
    }

    @Test
    fun `invalid or repeated indices in a ranking are ignored`() {
        val pool = ServerPool(testServers)
        pool.applyRanking(listOf(7, 1, 1, -1))
        assertEquals(listOf(testServers[1], testServers[0], testServers[2]), pool.sessionOrder())
    }
}
