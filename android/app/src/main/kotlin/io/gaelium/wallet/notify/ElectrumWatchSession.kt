package io.gaelium.wallet.notify

import io.gaelium.wallet.electrum.AppNetwork
import io.gaelium.wallet.electrum.ClientTransport
import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumSubscriptionClient
import io.gaelium.wallet.electrum.TxHistoryEntry
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.tls.ServerFingerprint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonPrimitive

/**
 * The network of one pass: ONE connection, through the application's only
 * network path ([AppNetwork]: pinned TLS to the three public servers, the
 * same [ElectrumSubscriptionClient] as the Home screen), opened for the
 * pass and closed after it. No reconnection loop: if the connection
 * drops, the pass stops and the next one starts over.
 */
class ElectrumWatchSession private constructor(
    private val client: ElectrumSubscriptionClient,
    private val scope: CoroutineScope,
) : WatchNetwork, AutoCloseable {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun status(scripthash: String): String? {
        val result = client.request("blockchain.scripthash.subscribe", buildJsonArray { add(JsonPrimitive(scripthash)) })
        return if (result is JsonNull) null else result.jsonPrimitive.content
    }

    override suspend fun history(scripthash: String): List<TxHistoryEntry> {
        val result = client.request("blockchain.scripthash.get_history", buildJsonArray { add(JsonPrimitive(scripthash)) })
        return json.decodeFromJsonElement(ListSerializer(TxHistoryEntry.serializer()), result)
    }

    override suspend fun rawTransaction(txid: String): String {
        val result = client.request(
            "blockchain.transaction.get",
            buildJsonArray {
                add(JsonPrimitive(txid))
                add(JsonPrimitive(false))
            },
        )
        return result.jsonPrimitive.content
    }

    override fun close() {
        client.disconnect()
        scope.cancel()
    }

    companion object {
        const val CONNECT_WAIT_MS = 20_000L

        /**
         * Opens a session on the first pinned server that answers, in the
         * order of the list. Null if none does (the pass is skipped).
         *
         * @param transportFactory tests only (measuring the bytes exchanged)
         */
        suspend fun open(
            servers: List<ServerFingerprint> = AppNetwork.servers,
            connectionFactory: ConnectionFactory = AppNetwork.connectionFactory(),
            transportFactory: ((ServerFingerprint) -> ClientTransport)? = null,
        ): ElectrumWatchSession? {
            val pool = ServerPool(servers)
            repeat(servers.size) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                val client = ElectrumSubscriptionClient(
                    serverPool = pool,
                    connectionFactory = connectionFactory,
                    autoReconnect = false,
                    transportFactory = transportFactory,
                )
                client.start(scope)
                val connected = withTimeoutOrNull(CONNECT_WAIT_MS) { client.connected.first { it } } != null
                if (connected) return ElectrumWatchSession(client, scope)
                client.disconnect()
                scope.cancel()
                pool.markFailure() ?: return null
            }
            return null
        }
    }
}
