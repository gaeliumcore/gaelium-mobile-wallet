package io.gaelium.wallet.network.tls

import java.net.InetSocketAddress
import java.security.SecureRandom
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

/**
 * Creates [SSLSocket] instances that enforce certificate pinning via
 * [PinnedTrustManager] and restrict the protocol to TLS 1.2+.
 *
 * Usage:
 * ```
 * val socket = PinnedSSLSocketFactory.create(server)
 * // socket is already connected + handshake complete
 * val writer = socket.getOutputStream().bufferedWriter()
 * ```
 */
object PinnedSSLSocketFactory {

    private val TLS_PROTOCOLS = arrayOf("TLSv1.2", "TLSv1.3")

    /**
     * Create a connected, handshake-completed [SSLSocket] to [server]
     * with certificate fingerprint pinning.
     *
     * The handshake is performed eagerly (via [SSLSocket.startHandshake])
     * so that fingerprint validation happens before any application data
     * is sent.
     *
     * @param server target server with pinned SHA-256 fingerprint
     * @param connectTimeoutMs TCP connect timeout in milliseconds
     * @param readTimeoutMs socket read timeout in milliseconds
     * @return a connected SSLSocket ready for I/O
     * @throws FingerprintMismatchException if the certificate does not
     *         match the pinned fingerprint
     * @throws java.net.SocketTimeoutException on connect/read timeout
     * @throws java.io.IOException on network errors
     */
    fun create(
        server: ServerFingerprint,
        connectTimeoutMs: Int = 5_000,
        readTimeoutMs: Int = 10_000,
    ): SSLSocket {
        val ctx = SSLContext.getInstance("TLSv1.2")
        ctx.init(null, arrayOf(PinnedTrustManager(server.sha256)), SecureRandom())

        val socket = ctx.socketFactory.createSocket() as SSLSocket
        try {
            socket.enabledProtocols = TLS_PROTOCOLS
            socket.connect(InetSocketAddress(server.host, server.port), connectTimeoutMs)
            socket.soTimeout = readTimeoutMs
            socket.startHandshake()
        } catch (e: Exception) {
            socket.close()
            throw e
        }
        return socket
    }
}
