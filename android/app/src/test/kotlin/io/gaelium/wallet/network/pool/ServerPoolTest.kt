package io.gaelium.wallet.network.pool

import io.gaelium.wallet.network.tls.ServerFingerprint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ServerPoolTest {

    /** In-memory persistence for JVM tests (no Android context needed). */
    private class InMemoryPersistence(private var index: Int? = null) : ServerPoolPersistence {
        override fun getPrimaryIndex(): Int? = index
        override fun setPrimaryIndex(index: Int) { this.index = index }
    }

    private val testServers = listOf(
        ServerFingerprint("host0", 50002, ByteArray(32) { 0 }),
        ServerFingerprint("host1", 50002, ByteArray(32) { 1 }),
        ServerFingerprint("host2", 50002, ByteArray(32) { 2 }),
    )

    @Test
    fun `first launch assigns random primary and persists`() {
        val persistence = InMemoryPersistence()
        // Random(42).nextInt(3) is deterministic
        val pool = ServerPool(testServers, persistence, Random(42))

        val expected = Random(42).nextInt(3)
        assertEquals(expected, pool.primaryIndex)
        assertEquals(expected, persistence.getPrimaryIndex())
    }

    @Test
    fun `second launch reuses persisted primary`() {
        val persistence = InMemoryPersistence(index = 1)
        val pool = ServerPool(testServers, persistence, Random(99))

        assertEquals(1, pool.primaryIndex)
        // Persistence unchanged (still 1, not overwritten)
        assertEquals(1, persistence.getPrimaryIndex())
    }

    @Test
    fun `currentServer returns primaryServer by default`() {
        val persistence = InMemoryPersistence(index = 1)
        val pool = ServerPool(testServers, persistence)

        assertEquals(testServers[1], pool.currentServer())
        assertEquals(pool.primaryServer, pool.currentServer())
    }

    @Test
    fun `markFailure moves to next server`() {
        val persistence = InMemoryPersistence(index = 1)
        val pool = ServerPool(testServers, persistence)

        val next = pool.markFailure()
        assertEquals(testServers[2], next)
        assertEquals(2, pool.currentIndex)
    }

    @Test
    fun `markFailure wraps around`() {
        val persistence = InMemoryPersistence(index = 2)
        val pool = ServerPool(testServers, persistence)

        val next = pool.markFailure()
        assertEquals(testServers[0], next)
        assertEquals(0, pool.currentIndex)
    }

    @Test
    fun `markFailure returns null when all servers exhausted`() {
        val persistence = InMemoryPersistence(index = 1)
        val pool = ServerPool(testServers, persistence)

        // 1st failure: 1 → 2
        val second = pool.markFailure()
        assertEquals(testServers[2], second)

        // 2nd failure: 2 → 0
        val third = pool.markFailure()
        assertEquals(testServers[0], third)

        // 3rd failure: all 3 tried → exhausted
        val exhausted = pool.markFailure()
        assertNull(exhausted)
    }

    @Test
    fun `resetToPrimary restores primary after failover`() {
        val persistence = InMemoryPersistence(index = 0)
        val pool = ServerPool(testServers, persistence)

        pool.markFailure() // 0 → 1
        pool.markFailure() // 1 → 2
        assertTrue(pool.failoverActive)

        pool.resetToPrimary()
        assertEquals(0, pool.currentIndex)
        assertFalse(pool.failoverActive)
        assertEquals(testServers[0], pool.currentServer())
    }

    @Test
    fun `failoverActive is false initially`() {
        val persistence = InMemoryPersistence(index = 0)
        val pool = ServerPool(testServers, persistence)
        assertFalse(pool.failoverActive)
    }

    @Test
    fun `failoverActive is true after markFailure`() {
        val persistence = InMemoryPersistence(index = 0)
        val pool = ServerPool(testServers, persistence)

        pool.markFailure()
        assertTrue(pool.failoverActive)
    }

    @Test
    fun `resetToPrimary allows new failover cycle`() {
        val persistence = InMemoryPersistence(index = 0)
        val pool = ServerPool(testServers, persistence)

        // Exhaust all servers
        pool.markFailure() // 0 → 1
        pool.markFailure() // 1 → 2
        assertNull(pool.markFailure()) // exhausted

        // Reset and try again
        pool.resetToPrimary()
        assertEquals(0, pool.currentIndex)

        val next = pool.markFailure()
        assertEquals(testServers[1], next)
    }

    @Test
    fun `persisted index out of range triggers new random assign`() {
        val persistence = InMemoryPersistence(index = 99)
        val pool = ServerPool(testServers, persistence, Random(7))

        val expected = Random(7).nextInt(3)
        assertEquals(expected, pool.primaryIndex)
        assertEquals(expected, persistence.getPrimaryIndex())
    }
}
