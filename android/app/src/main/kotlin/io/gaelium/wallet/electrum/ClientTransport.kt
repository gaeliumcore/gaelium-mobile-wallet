package io.gaelium.wallet.electrum

/**
 * Abstraction over a TCP connection for testability.
 *
 * The real implementation wraps [java.net.Socket]. Tests inject a mock
 * that feeds pre-configured responses and captures written lines.
 */
interface ClientTransport {
    fun connect(host: String, port: Int, connectTimeoutMs: Int)
    fun writeLine(line: String)
    fun readLine(): String?
    fun close()
}
