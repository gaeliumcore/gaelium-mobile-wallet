package io.gaelium.wallet.electrum

import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Real TCP transport backed by [java.net.Socket].
 *
 * Can be constructed empty (for legacy/test use with [connect]) or
 * with an existing connected [Socket] (wrapping a socket from
 * [ConnectionFactory]).
 */
class SocketClientTransport(existingSocket: Socket? = null) : ClientTransport {
    private var socket: Socket? = existingSocket
    private var reader: BoundedLineReader? = existingSocket?.let {
        BoundedLineReader(it.getInputStream())
    }
    private var writer: BufferedWriter? = existingSocket?.let {
        BufferedWriter(OutputStreamWriter(it.getOutputStream(), Charsets.UTF_8))
    }

    override fun connect(host: String, port: Int, connectTimeoutMs: Int) {
        val s = Socket()
        s.connect(InetSocketAddress(host, port), connectTimeoutMs)
        socket = s
        reader = BoundedLineReader(s.getInputStream())
        writer = BufferedWriter(OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8))
    }

    override fun writeLine(line: String) {
        val w = writer ?: throw java.io.IOException("Not connected")
        w.write(line)
        w.write("\n")
        w.flush()
    }

    /**
     * Next line from the server. A line beyond [BoundedLineReader.MAX_LINE_BYTES]
     * closes the connection and throws [ElectrumException.NetworkError].
     */
    override fun readLine(): String? = try {
        reader?.readLine()
    } catch (e: ElectrumException.NetworkError) {
        close()
        throw e
    }

    override fun close() {
        try { socket?.close() } catch (_: Exception) {}
    }
}
