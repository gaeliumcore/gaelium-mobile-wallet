package io.gaelium.wallet.electrum

import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.tls.ServerFingerprint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Long-lived ElectrumX client with subscription support.
 *
 * Maintains a persistent TCP connection and a read loop that dispatches
 * server responses and push notifications. Supports
 * blockchain.scripthash.subscribe for live balance updates.
 *
 * On socket failure, reconnects with exponential backoff. After
 * [CONSECUTIVE_FAILS_BEFORE_SWITCH] consecutive failures on the same
 * server, switches to the next server via [ServerPool.markFailure].
 * Re-subscribes to all tracked scripthashes automatically on reconnect.
 */
class ElectrumSubscriptionClient(
    private val serverPool: ServerPool,
    private val connectionFactory: ConnectionFactory,
    private val requestTimeoutMs: Long = 15_000L,
    private val autoReconnect: Boolean = true,
    internal val initialBackoffMs: Long = 1_000L,
    internal val maxBackoffMs: Long = 30_000L,
    private val consecutiveFailsBeforeSwitch: Int = CONSECUTIVE_FAILS_BEFORE_SWITCH,
    // Test hook: if non-null, called instead of connectionFactory to
    // create a transport. The returned transport must be ready to use.
    private val transportFactory: ((ServerFingerprint) -> ClientTransport)? = null,
    /**
     * Where the blocking socket I/O runs. Always Dispatchers.IO in the
     * application; unit tests pass their test dispatcher.
     */
    private val ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val nextId = AtomicLong(0)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<JsonElement>>()
    private val trackedScripthashes = ConcurrentHashMap.newKeySet<String>()
    private val writeMutex = Mutex()

    @Volatile
    private var transport: ClientTransport? = null
    private var connectionJob: Job? = null

    private val _notifications = MutableSharedFlow<ScripthashNotification>(extraBufferCapacity = 64)
    val notifications: SharedFlow<ScripthashNotification> = _notifications.asSharedFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    /**
     * Start the persistent connection loop in the given scope.
     * Automatically connects, runs the read loop, and reconnects on failure.
     */
    fun start(scope: CoroutineScope) {
        connectionJob?.cancel()
        connectionJob = scope.launch {
            connectLoop()
        }
    }

    /**
     * Register a scripthash for subscription and subscribe if connected.
     * On reconnect, all tracked scripthashes are automatically re-subscribed.
     *
     * @return the current status hash, or null if not connected / no history
     */
    suspend fun watchScripthash(scripthash: String): String? {
        trackedScripthashes.add(scripthash)
        if (!_connected.value) return null
        return try {
            val result = request(
                "blockchain.scripthash.subscribe",
                buildJsonArray { add(JsonPrimitive(scripthash)) },
            )
            if (result is JsonNull) null else result.jsonPrimitive.content
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Send a JSON-RPC request on the persistent connection and wait for
     * the response. Times out after [requestTimeoutMs].
     */
    suspend fun request(method: String, params: JsonElement): JsonElement {
        val id = nextId.incrementAndGet()
        val deferred = CompletableDeferred<JsonElement>()
        pending[id] = deferred

        val line = json.encodeToString(
            ElectrumRequest.serializer(),
            ElectrumRequest(id = id, method = method, params = params),
        )

        try {
            writeMutex.withLock {
                withContext(ioDispatcher) {
                    transport?.writeLine(line)
                        ?: throw ElectrumException.NetworkError("Not connected")
                }
            }
        } catch (e: Exception) {
            pending.remove(id)
            throw if (e is ElectrumException) e
            else ElectrumException.NetworkError("Write failed", e)
        }

        return withTimeout(requestTimeoutMs) {
            deferred.await()
        }
    }

    /**
     * Disconnect and stop reconnecting. Clears all tracked scripthashes.
     */
    fun disconnect() {
        connectionJob?.cancel()
        connectionJob = null
        transport?.close()
        transport = null
        _connected.value = false
        failPending()
        trackedScripthashes.clear()
    }

    private suspend fun connectLoop() {
        var attempt = 0
        var consecutiveFails = 0
        while (currentCoroutineContext().isActive) {
            val server = serverPool.currentServer()
            try {
                val t = withContext(ioDispatcher) {
                    transportFactory?.invoke(server) ?: run {
                        val socket = connectionFactory.connect(server)
                        SocketClientTransport(socket)
                    }
                }
                transport = t
                _connected.value = true
                attempt = 0
                consecutiveFails = 0

                coroutineScope {
                    // Read loop in a child coroutine on IO
                    launch(ioDispatcher) {
                        try {
                            while (isActive) {
                                val line = transport?.readLine() ?: break
                                dispatch(line)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Socket error — let launch complete, triggering reconnect
                        }
                    }

                    // Re-subscribe to all tracked scripthashes on (re)connect
                    for (sh in trackedScripthashes.toList()) {
                        try {
                            request(
                                "blockchain.scripthash.subscribe",
                                buildJsonArray { add(JsonPrimitive(sh)) },
                            )
                            _notifications.emit(ScripthashNotification(sh, null))
                        } catch (_: Exception) { }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { }

            // Connection lost or failed to connect
            _connected.value = false
            transport?.close()
            transport = null
            failPending()

            if (!autoReconnect) break

            // Track consecutive failures and switch server if needed
            consecutiveFails++
            if (consecutiveFails >= consecutiveFailsBeforeSwitch) {
                serverPool.markFailure()
                consecutiveFails = 0
            }

            val backoffMs = minOf(initialBackoffMs * (1L shl minOf(attempt, 4)), maxBackoffMs)
            attempt++
            delay(backoffMs)
        }
    }

    private suspend fun dispatch(line: String) {
        try {
            val obj = json.parseToJsonElement(line).jsonObject

            val idElement = obj["id"]
            if (idElement != null && idElement !is JsonNull) {
                // Response to a request we sent
                val id = idElement.jsonPrimitive.long
                val deferred = pending.remove(id) ?: return

                val error = obj["error"]
                if (error != null && error !is JsonNull) {
                    val err = json.decodeFromJsonElement(ElectrumError.serializer(), error)
                    deferred.completeExceptionally(
                        ElectrumException.ProtocolError(err.code, err.message)
                    )
                } else {
                    deferred.complete(obj["result"] ?: JsonNull)
                }
            } else if (obj.containsKey("method")) {
                // Server-initiated notification
                val method = obj["method"]!!.jsonPrimitive.content
                if (method == "blockchain.scripthash.subscribe") {
                    val params = obj["params"]!!.jsonArray
                    val scripthash = params[0].jsonPrimitive.content
                    val status = params.getOrNull(1)?.let {
                        if (it is JsonNull) null else it.jsonPrimitive.contentOrNull
                    }
                    _notifications.emit(ScripthashNotification(scripthash, status))
                }
            }
        } catch (_: Exception) {
            // Malformed message, skip
        }
    }

    private fun failPending() {
        val error = ElectrumException.NetworkError("Connection lost")
        pending.forEach { (_, d) -> d.completeExceptionally(error) }
        pending.clear()
    }

    companion object {
        const val CONSECUTIVE_FAILS_BEFORE_SWITCH = 5
    }
}
