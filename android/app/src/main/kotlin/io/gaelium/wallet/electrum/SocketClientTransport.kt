package io.gaelium.wallet.electrum

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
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
    private var reader: BufferedReader? = existingSocket?.let {
        BufferedReader(InputStreamReader(it.getInputStream(), Charsets.UTF_8))
    }
    private var writer: BufferedWriter? = existingSocket?.let {
        BufferedWriter(OutputStreamWriter(it.getOutputStream(), Charsets.UTF_8))
    }

    override fun connect(host: String, port: Int, connectTimeoutMs: Int) {
        val s = Socket()
        s.connect(InetSocketAddress(host, port), connectTimeoutMs)
        socket = s
        reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
        writer = BufferedWriter(OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8))
    }

    override fun writeLine(line: String) {
        val w = writer ?: throw java.io.IOException("Not connected")
        w.write(line)
        w.write("\n")
        w.flush()
    }

    override fun readLine(): String? = reader?.readLine()

    override fun close() {
        try { socket?.close() } catch (_: Exception) {}
    }
}
