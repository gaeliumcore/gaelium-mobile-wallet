package io.gaelium.wallet.network.pool

import io.gaelium.wallet.network.tls.ServerFingerprint
import io.gaelium.wallet.network.tls.TrustedFingerprints
import kotlin.random.Random

/**
 * Sticky-primary server pool with session-scoped failover.
 *
 * **Strategy:**
 * - On first launch a random primary is assigned and persisted so that
 *   different wallets naturally distribute load across servers.
 * - All requests go to the primary until the caller reports a failure
 *   via [markFailure].
 * - On failure the pool advances to the next server in list order
 *   (wrap-around). If all servers have been tried the pool signals
 *   exhaustion by returning `null`.
 * - Failover is session-scoped: restarting the app (or calling
 *   [resetToPrimary]) retries the persisted primary first.
 *
 * **Important:** This class performs NO network I/O. It is a pure state
 * machine. The caller ([ElectrumClient]) is responsible for making
 * connections, catching failures, and calling [markFailure] / retry.
 */
class ServerPool(
    private val servers: List<ServerFingerprint> = TrustedFingerprints.ALL_NODES,
    private val persistence: ServerPoolPersistence,
    private val random: Random = Random.Default,
) {
    init {
        require(servers.isNotEmpty()) { "Server list must not be empty" }
    }

    /** Persisted primary index, assigned once on first launch. */
    val primaryIndex: Int

    /** The persisted primary server. */
    val primaryServer: ServerFingerprint
        get() = servers[primaryIndex]

    // --- Session state (in-memory, not persisted) ---

    private var _currentIndex: Int
    private var _failCount: Int = 0

    /** Index of the server currently in use for this session. */
    val currentIndex: Int get() = _currentIndex

    /** True if the session has failed over from the primary. */
    val failoverActive: Boolean get() = _currentIndex != primaryIndex

    init {
        val persisted = persistence.getPrimaryIndex()
        if (persisted != null && persisted in servers.indices) {
            primaryIndex = persisted
        } else {
            primaryIndex = random.nextInt(servers.size)
            persistence.setPrimaryIndex(primaryIndex)
        }
        _currentIndex = primaryIndex
    }

    /**
     * Return the server to use for the current request.
     */
    fun currentServer(): ServerFingerprint = servers[_currentIndex]

    /**
     * Report that the current server failed. Advances to the next
     * server in the list (wrapping around).
     *
     * @return the next server to try, or `null` if all servers in the
     *         pool have been exhausted during this session (full cycle
     *         back to primary).
     */
    fun markFailure(): ServerFingerprint? {
        _failCount++
        if (_failCount >= servers.size) {
            // Every server has been tried once — pool exhausted.
            return null
        }
        _currentIndex = (_currentIndex + 1) % servers.size
        return servers[_currentIndex]
    }

    /**
     * Reset to the persisted primary server. Clears all session
     * failover state. Typically called on app restart or when the
     * user explicitly wants to retry the primary.
     */
    fun resetToPrimary() {
        _currentIndex = primaryIndex
        _failCount = 0
    }
}
