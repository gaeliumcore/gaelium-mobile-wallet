package io.gaelium.wallet.electrum

import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.util.ScriptHashUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedWriter
import java.io.IOException
import java.io.OutputStreamWriter
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong

/**
 * Minimalist ElectrumX client for the Gaelium wallet.
 *
 * Design goals:
 *  - Simple: one request per connection, no persistent socket, no subscriptions.
 *  - Portable: uses standard java.net.Socket, works on plain JVM and Android.
 *  - Async: all I/O runs on Dispatchers.IO via suspend functions.
 *  - Safe: strict JSON-RPC 2.0, request/response id matching, typed exceptions.
 *  - Resilient: multi-server failover via [ServerPool], TLS via [ConnectionFactory].
 *
 * **Retry policy:**
 *  - Up to [RETRIES_PER_SERVER] attempts on the current server before failover.
 *  - On exhaustion, [ServerPool.markFailure] advances to the next server.
 *  - Total attempts capped at [MAX_TOTAL_ATTEMPTS] (default 6 = 3 servers × 2).
 */
class ElectrumClient(
    private val serverPool: ServerPool,
    private val connectionFactory: ConnectionFactory,
    private val retriesPerServer: Int = RETRIES_PER_SERVER,
    private val maxTotalAttempts: Int = MAX_TOTAL_ATTEMPTS,
    /**
     * Where the blocking socket I/O runs. Always Dispatchers.IO in the
     * application; unit tests pass their test dispatcher so that no real
     * thread outlives a test.
     */
    private val ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
) {

    private val requestIdCounter = AtomicLong(0)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * Open a connected socket using the retry policy.
     *
     * Tries up to [retriesPerServer] times on the current server. On
     * exhaustion, calls [ServerPool.markFailure] to advance. Stops after
     * [maxTotalAttempts] total attempts or when the pool is exhausted.
     */
    internal fun connectWithRetry(): Socket {
        var totalAttempts = 0
        var consecutiveFails = 0

        while (totalAttempts < maxTotalAttempts) {
            val server = serverPool.currentServer()
            totalAttempts++
            try {
                return connectionFactory.connect(server)
            } catch (e: IOException) {
                consecutiveFails++
                if (consecutiveFails >= retriesPerServer) {
                    val next = serverPool.markFailure()
                        ?: throw ElectrumException.NetworkError(
                            "All servers exhausted after $totalAttempts attempts",
                            e,
                        )
                    consecutiveFails = 0
                }
            } catch (e: Exception) {
                throw ElectrumException.NetworkError(
                    "Failed to connect to ${server.host}:${server.port}",
                    e,
                )
            }
        }
        throw ElectrumException.NetworkError(
            "Max connection attempts ($maxTotalAttempts) exceeded",
        )
    }

    /**
     * Send a single JSON-RPC 2.0 request and wait for the response.
     *
     * Opens a connection via [connectWithRetry] (multi-server failover),
     * sends the request as a single line terminated by \n, reads a single
     * line response, closes the socket.
     *
     * @param method the Electrum method name (e.g. "server.version")
     * @param params the JSON parameters (array or object)
     * @return the raw JsonElement in the "result" field of the response
     * @throws ElectrumException on any error
     */
    suspend fun call(method: String, params: JsonElement): JsonElement =
        withContext(ioDispatcher) {
            val requestId = requestIdCounter.incrementAndGet()
            val request = ElectrumRequest(
                id = requestId,
                method = method,
                params = params,
            )

            val requestLine = json.encodeToString(ElectrumRequest.serializer(), request)

            val socket = connectWithRetry()
            try {
                val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
                // Bounded in size: a line beyond 8 MiB is refused and the
                // socket is closed by the finally below.
                val reader = BoundedLineReader(socket.getInputStream())

                try {
                    writer.write(requestLine)
                    writer.write("\n")
                    writer.flush()
                } catch (e: Exception) {
                    throw ElectrumException.NetworkError("Failed to send request", e)
                }

                val responseLine = try {
                    reader.readLine()
                        ?: throw ElectrumException.NetworkError("Server closed connection")
                } catch (e: ElectrumException) {
                    throw e
                } catch (e: Exception) {
                    throw ElectrumException.NetworkError("Failed to read response", e)
                }

                val response = try {
                    json.decodeFromString(ElectrumResponse.serializer(), responseLine)
                } catch (e: Exception) {
                    throw ElectrumException.InvalidResponse(
                        "Cannot parse server response as JSON-RPC 2.0: $responseLine",
                        e,
                    )
                }

                if (response.id != requestId) {
                    throw ElectrumException.IdMismatch(
                        expected = requestId,
                        actual = response.id,
                    )
                }

                response.error?.let { err ->
                    throw ElectrumException.ProtocolError(err.code, err.message)
                }

                response.result
                    ?: throw ElectrumException.InvalidResponse(
                        "Response has neither result nor error field",
                    )
            } finally {
                try {
                    socket.close()
                } catch (_: Exception) {
                    // Best effort, ignore close errors
                }
            }
        }

    /**
     * Convenience helper for methods that take an empty parameter list.
     */
    suspend fun call(method: String): JsonElement =
        call(method, JsonArray(emptyList()))

    /**
     * Fetch the current chain tip from the server via
     * blockchain.headers.subscribe. Returns the height and the raw
     * hex-encoded block header.
     *
     * Note: in v0 we do NOT subscribe to future block notifications
     * because we do not hold a persistent socket. Each call opens a
     * fresh connection, retrieves the current tip, then closes.
     */
    suspend fun getBlockchainHeaders(): BlockchainHeaders {
        val result = call(method = "blockchain.headers.subscribe")
        return try {
            json.decodeFromJsonElement(BlockchainHeaders.serializer(), result)
        } catch (e: Exception) {
            throw ElectrumException.InvalidResponse(
                "Cannot decode blockchain.headers.subscribe response: $result",
                e,
            )
        }
    }

    /**
     * Query the confirmed and unconfirmed balance for a scripthash via
     * blockchain.scripthash.get_balance.
     *
     * The [scripthash] must be the Electrum scripthash, not an address.
     * See ScriptHashUtil.addressToScriptHash() for the conversion.
     *
     * @param scripthash lowercase hex, 64 characters
     * @return typed Balance with confirmed and unconfirmed satoshis
     */
    suspend fun getBalance(scripthash: String): Balance {
        require(scripthash.length == 64) {
            "Scripthash must be 64 hex characters, got ${scripthash.length}: $scripthash"
        }
        val result = call(
            method = "blockchain.scripthash.get_balance",
            params = kotlinx.serialization.json.buildJsonArray {
                add(kotlinx.serialization.json.JsonPrimitive(scripthash))
            },
        )
        return try {
            json.decodeFromJsonElement(Balance.serializer(), result)
        } catch (e: Exception) {
            throw ElectrumException.InvalidResponse(
                "Cannot decode blockchain.scripthash.get_balance response: $result",
                e,
            )
        }
    }

    /**
     * High-level helper: convert a Gaelium address to its scripthash and
     * query the balance in one call. This is what wallet UI code should
     * normally use.
     *
     * @param address the Gaelium address (must start with 'G')
     * @param params the NetworkParameters, currently GaeliumMainNetParams.instance
     * @return the Balance (confirmed and unconfirmed satoshis)
     * @throws IllegalArgumentException if the address is invalid for this network
     */
    suspend fun getBalanceForAddress(
        address: String,
        params: org.bitcoinj.core.NetworkParameters,
    ): Balance {
        val scripthash = ScriptHashUtil.addressToScriptHash(address, params)
        return getBalance(scripthash)
    }

    /**
     * Fetch the transaction history for a scripthash via
     * blockchain.scripthash.get_history.
     *
     * @param scripthash lowercase hex, 64 characters
     * @return list of TxHistoryEntry, oldest first (height ascending),
     *   empty list if no history
     */
    suspend fun getHistory(scripthash: String): List<TxHistoryEntry> {
        require(scripthash.length == 64) {
            "Scripthash must be 64 hex characters, got ${scripthash.length}"
        }
        val result = call(
            method = "blockchain.scripthash.get_history",
            params = kotlinx.serialization.json.buildJsonArray {
                add(kotlinx.serialization.json.JsonPrimitive(scripthash))
            },
        )
        return try {
            json.decodeFromJsonElement(
                kotlinx.serialization.builtins.ListSerializer(TxHistoryEntry.serializer()),
                result,
            )
        } catch (e: Exception) {
            throw ElectrumException.InvalidResponse(
                "Cannot decode blockchain.scripthash.get_history response: $result",
                e,
            )
        }
    }

    /**
     * High-level helper: query the transaction history for an address.
     */
    suspend fun getHistoryForAddress(
        address: String,
        params: org.bitcoinj.core.NetworkParameters,
    ): List<TxHistoryEntry> {
        val scripthash = ScriptHashUtil.addressToScriptHash(address, params)
        return getHistory(scripthash)
    }

    /**
     * Fetch the unspent transaction outputs (UTXOs) for a scripthash
     * via blockchain.scripthash.listunspent.
     *
     * This is the essential building block for constructing outgoing
     * transactions: pick UTXOs from this list, sum their values, produce
     * a signed transaction that consumes them.
     *
     * @param scripthash lowercase hex, 64 characters
     * @return list of Utxo entries, may be empty
     */
    suspend fun listUnspent(scripthash: String): List<Utxo> {
        require(scripthash.length == 64) {
            "Scripthash must be 64 hex characters, got ${scripthash.length}"
        }
        val result = call(
            method = "blockchain.scripthash.listunspent",
            params = kotlinx.serialization.json.buildJsonArray {
                add(kotlinx.serialization.json.JsonPrimitive(scripthash))
            },
        )
        return try {
            json.decodeFromJsonElement(
                kotlinx.serialization.builtins.ListSerializer(Utxo.serializer()),
                result,
            )
        } catch (e: Exception) {
            throw ElectrumException.InvalidResponse(
                "Cannot decode blockchain.scripthash.listunspent response: $result",
                e,
            )
        }
    }

    /**
     * High-level helper: list unspent outputs for an address.
     */
    suspend fun listUnspentForAddress(
        address: String,
        params: org.bitcoinj.core.NetworkParameters,
    ): List<Utxo> {
        val scripthash = ScriptHashUtil.addressToScriptHash(address, params)
        return listUnspent(scripthash)
    }

    /**
     * Fetch the raw hex bytes of a transaction via
     * blockchain.transaction.get with verbose=false.
     *
     * The raw hex format is canonical and can be decoded by any
     * Bitcoin-lineage parser, including bitcoinj (see getTransaction()
     * for a typed wrapper).
     *
     * @param txHash the transaction hash, lowercase hex, 64 chars
     * @return the raw transaction as lowercase hex string
     */
    suspend fun getTransactionHex(txHash: String): String {
        require(txHash.length == 64) {
            "Transaction hash must be 64 hex characters, got ${txHash.length}"
        }
        val result = call(
            method = "blockchain.transaction.get",
            params = kotlinx.serialization.json.buildJsonArray {
                add(kotlinx.serialization.json.JsonPrimitive(txHash))
                add(kotlinx.serialization.json.JsonPrimitive(false))
            },
        )
        return try {
            result.jsonPrimitive.content
        } catch (e: Exception) {
            throw ElectrumException.InvalidResponse(
                "Cannot decode blockchain.transaction.get response: $result",
                e,
            )
        }
    }

    /**
     * Fetch a transaction and decode it into a typed bitcoinj Transaction.
     *
     * This is the wallet-friendly entry point: from a tx hash you get a
     * fully parsed Transaction with typed vin, vout, values, etc.
     *
     * @param txHash the transaction hash, lowercase hex, 64 chars
     * @param params the NetworkParameters (GaeliumMainNetParams.instance)
     * @return the parsed bitcoinj Transaction
     */
    suspend fun getTransaction(
        txHash: String,
        params: org.bitcoinj.core.NetworkParameters,
    ): org.bitcoinj.core.Transaction {
        val hex = getTransactionHex(txHash)
        val bytes = try {
            org.bitcoinj.core.Utils.HEX.decode(hex)
        } catch (e: Exception) {
            throw ElectrumException.InvalidResponse(
                "Server returned non-hex tx bytes for $txHash",
                e,
            )
        }
        return try {
            org.bitcoinj.core.Transaction(params, bytes)
        } catch (e: Exception) {
            throw ElectrumException.InvalidResponse(
                "bitcoinj could not parse transaction $txHash",
                e,
            )
        }
    }

    /**
     * Broadcast a signed transaction to the Gaelium network via
     * blockchain.transaction.broadcast.
     *
     * The server validates the transaction and, if accepted, propagates
     * it to the P2P network via the underlying Gaelium daemon. The
     * returned string is the transaction hash (txid) as reported by
     * the server, which should match the txid of the local tx object.
     *
     * @param rawHex the raw serialized transaction in lowercase hex
     * @return the txid returned by the server
     * @throws ElectrumException.ProtocolError if the server rejects
     *   the transaction (bad format, missing inputs, insufficient fee,
     *   already in mempool, etc.). The error message typically explains
     *   the reason.
     */
    suspend fun broadcastTransaction(rawHex: String): String {
        require(rawHex.isNotEmpty()) { "Raw hex cannot be empty" }
        require(rawHex.length % 2 == 0) { "Raw hex must have even length" }
        require(rawHex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            "Raw hex must contain only hexadecimal characters"
        }

        val result = call(
            method = "blockchain.transaction.broadcast",
            params = kotlinx.serialization.json.buildJsonArray {
                add(kotlinx.serialization.json.JsonPrimitive(rawHex.lowercase()))
            },
        )
        return try {
            result.jsonPrimitive.content
        } catch (e: Exception) {
            throw ElectrumException.InvalidResponse(
                "Cannot decode broadcast response: $result",
                e,
            )
        }
    }

    companion object {
        /** How many times to attempt the same server before failover. */
        const val RETRIES_PER_SERVER = 2
        /** Maximum total connection attempts across all servers. */
        const val MAX_TOTAL_ATTEMPTS = 6
    }
}
