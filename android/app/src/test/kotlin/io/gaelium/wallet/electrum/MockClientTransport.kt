package io.gaelium.wallet.electrum

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Mock [ClientTransport] for unit tests.
 *
 * [readLine] blocks on an internal queue — feed it lines with [enqueue]
 * or trigger a disconnect with [enqueueDisconnect].
 *
 * Use [onRequest] to auto-respond when the client writes a JSON-RPC request.
 */
class MockClientTransport : ClientTransport {

    private val readQueue = LinkedBlockingQueue<String>()
    val written = CopyOnWriteArrayList<String>()
    var connectCount = 0
        private set
    var shouldFailConnect = false
    @Volatile
    private var closed = false

    private val json = Json { ignoreUnknownKeys = true }
    private val responders = CopyOnWriteArrayList<(JsonObject) -> String?>()

    fun onRequest(handler: (JsonObject) -> String?) {
        responders.add(handler)
    }

    fun enqueue(line: String) {
        readQueue.put(line)
    }

    fun enqueueDisconnect() {
        readQueue.put(DISCONNECT)
    }

    override fun connect(host: String, port: Int, connectTimeoutMs: Int) {
        if (shouldFailConnect) throw IOException("Mock connect failure")
        closed = false
        connectCount++
    }

    override fun writeLine(line: String) {
        written.add(line)
        try {
            val obj = json.parseToJsonElement(line).jsonObject
            for (h in responders) {
                val resp = h(obj)
                if (resp != null) {
                    readQueue.put(resp)
                    break
                }
            }
        } catch (_: Exception) { }
    }

    override fun readLine(): String? {
        while (!closed) {
            val item = readQueue.poll(100, TimeUnit.MILLISECONDS) ?: continue
            return if (item == DISCONNECT) null else item
        }
        return null
    }

    override fun close() {
        closed = true
    }

    companion object {
        private const val DISCONNECT = "\u0000__DISCONNECT__\u0000"
    }
}
