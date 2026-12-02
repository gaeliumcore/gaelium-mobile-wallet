package io.gaelium.wallet.electrum

import io.gaelium.wallet.network.tls.PinnedSSLSocketFactory
import io.gaelium.wallet.network.tls.ServerFingerprint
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
