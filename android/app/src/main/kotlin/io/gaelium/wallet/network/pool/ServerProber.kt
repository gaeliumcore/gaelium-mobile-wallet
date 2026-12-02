package io.gaelium.wallet.network.pool

import io.gaelium.wallet.electrum.BoundedLineReader
import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.network.tls.ServerFingerprint
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Measures the servers at launch: all of them in PARALLEL,
 * each through the application's pinned TLS connection factory, with one
 * `server.version` request read through the size-bounded reader.
 * A server that does not answer correctly within [timeoutMs] is left out.
 * Nothing is shown to the user.
 */
class ServerProber(
    private val servers: List<ServerFingerprint>,
    private val connectionFactory: ConnectionFactory,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::nanoTime,
) {
    /** Outcome for one server: [latencyMs] is null if it was left out. */
    data class Probe(val index: Int, val server: ServerFingerprint, val latencyMs: Long?, val error: String?)

    suspend fun probe(): List<Probe> = coroutineScope {
        servers.mapIndexed { index, server ->
            async(ioDispatcher) {
                withTimeoutOrNull(timeoutMs) {
                    runInterruptible { probeOne(index, server) }
                } ?: Probe(index, server, null, "no answer within $timeoutMs ms")
            }
        }.awaitAll()
    }

    /** Indices of the servers that answered, fastest first. */
    fun ranking(probes: List<Probe>): List<Int> =
        probes.filter { it.latencyMs != null }.sortedBy { it.latencyMs }.map { it.index }

    private fun probeOne(index: Int, server: ServerFingerprint): Probe {
        val started = clock()
        return try {
            connectionFactory.connect(server).use { socket ->
                socket.soTimeout = timeoutMs.toInt()
                socket.getOutputStream().apply {
                    write(REQUEST.toByteArray(Charsets.UTF_8))
                    flush()
                }
                val line = BoundedLineReader(socket.getInputStream()).readLine()
                    ?: return Probe(index, server, null, "closed without answering")
                val answer = json.parseToJsonElement(line).jsonObject
                val idOk = answer["id"]?.jsonPrimitive?.longOrNull == PROBE_ID
                val result = answer["result"]
                if (!idOk || result == null || result is JsonNull) {
                    return Probe(index, server, null, "unexpected answer")
                }
                Probe(index, server, (clock() - started) / 1_000_000, null)
            }
        } catch (e: Exception) {
            Probe(index, server, null, e.javaClass.simpleName)
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 3_000L
        private const val PROBE_ID = 0L
        private const val REQUEST =
            "{\"jsonrpc\":\"2.0\",\"id\":0,\"method\":\"server.version\",\"params\":[\"Gaelium\",\"1.4\"]}\n"
        private val json = Json { ignoreUnknownKeys = true }
    }
}
