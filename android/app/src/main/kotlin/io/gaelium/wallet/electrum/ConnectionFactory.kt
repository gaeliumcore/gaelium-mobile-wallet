package io.gaelium.wallet.electrum

import io.gaelium.wallet.network.tls.PinnedSSLSocketFactory
import io.gaelium.wallet.network.tls.ServerFingerprint
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Abstraction for creating connected sockets to an ElectrumX server.
 * Production uses TLS with certificate pinning; tests use fakes.
 */
interface ConnectionFactory {
    fun connect(server: ServerFingerprint): Socket
}

/**
 * Production [ConnectionFactory] using [PinnedSSLSocketFactory] for
 * TLS 1.2+ with certificate fingerprint pinning.
 */
class TlsConnectionFactory(
    private val connectTimeoutMs: Int = 5_000,
    private val readTimeoutMs: Int = 10_000,
) : ConnectionFactory {
    override fun connect(server: ServerFingerprint): Socket =
        PinnedSSLSocketFactory.create(server, connectTimeoutMs, readTimeoutMs)
}

/**
 * Plain TCP [ConnectionFactory] for debug LAN development.
 * Ignores the [ServerFingerprint] and connects to a fixed host/port.
 */
class PlainConnectionFactory(
    private val host: String,
    private val port: Int,
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 30_000,
) : ConnectionFactory {
    override fun connect(server: ServerFingerprint): Socket {
        val socket = Socket()
        socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
        socket.soTimeout = readTimeoutMs
        return socket
    }
}
