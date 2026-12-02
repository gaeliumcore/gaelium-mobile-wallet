package io.gaelium.wallet.network.pool

import io.gaelium.wallet.network.tls.ServerFingerprint
import io.gaelium.wallet.network.tls.TrustedFingerprints

/**
 * Session-ordered server pool with failover.
 *
 * **Strategy:**
 * - At each launch the servers are measured ([ServerProber]); the fastest
 *   becomes the primary for the session and the others back it up in
 *   order of speed ([applyRanking]). Nothing is persisted: there is no
 *   longer a primary drawn at random and kept forever.
 * - Until a ranking is applied (or if no server answered the probe), the
 *   order is the list order.
 * - All requests go to the current server until the caller reports a
 *   failure via [markFailure], which advances to the next server of the
 *   session order (wrap-around). Once every server has been tried the
 *   pool signals exhaustion by returning `null` (unchanged behaviour).
 *
 * **Important:** This class performs NO network I/O. It is a pure state
 * machine, shared by the request client and the subscription client.
 */
class ServerPool(
    private val servers: List<ServerFingerprint> = TrustedFingerprints.ALL_NODES,
) {
    init {
        require(servers.isNotEmpty()) { "Server list must not be empty" }
    }

    /** Server indices in session order: primary first. */
    private var order: List<Int> = servers.indices.toList()
    private var position = 0
    private var failCount = 0

    /** Index (in the server list) of the session primary. */
    val primaryIndex: Int @Synchronized get() = order[0]

    /** The session primary. */
    val primaryServer: ServerFingerprint get() = servers[primaryIndex]

    /** Index of the server currently in use for this session. */
    val currentIndex: Int @Synchronized get() = order[position]

    /** True if the session has failed over from the primary. */
    val failoverActive: Boolean @Synchronized get() = position != 0

    /** The servers in session order (primary first). */
    @Synchronized
    fun sessionOrder(): List<ServerFingerprint> = order.map { servers[it] }

    /** Return the server to use for the current request. */
    @Synchronized
    fun currentServer(): ServerFingerprint = servers[order[position]]

    /**
     * Report that the current server failed. Advances to the next server
     * of the session order (wrapping around).
     *
     * @return the next server to try, or `null` if all servers in the pool
     *         have been exhausted during this session.
     */
    @Synchronized
    fun markFailure(): ServerFingerprint? {
        failCount++
        if (failCount >= servers.size) {
            // Every server has been tried once: pool exhausted.
            return null
        }
        position = (position + 1) % servers.size
        return servers[order[position]]
    }

    /** Back to the session primary, failover state cleared. */
    @Synchronized
    fun resetToPrimary() {
        position = 0
        failCount = 0
    }

    /**
     * Install the order measured at launch: [fastestFirst] holds the
     * indices of the servers that answered, fastest first. They become the
     * primary and its first backups; servers that did not answer come last,
     * in list order. An empty ranking (no server answered) changes nothing.
     */
    @Synchronized
    fun applyRanking(fastestFirst: List<Int>) {
        val ranked = fastestFirst.filter { it in servers.indices }.distinct()
        if (ranked.isEmpty()) return
        order = ranked + servers.indices.filter { it !in ranked }
        position = 0
        failCount = 0
    }
}
