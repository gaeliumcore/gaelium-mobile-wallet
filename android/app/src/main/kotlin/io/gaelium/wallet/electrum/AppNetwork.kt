package io.gaelium.wallet.electrum

import io.gaelium.wallet.network.tls.ServerFingerprint
import io.gaelium.wallet.network.tls.TrustedFingerprints

/**
 * The one network path of the application, identical in every build
 * variant: TLS to the three public ElectrumX servers, each pinned to its
 * certificate SHA-256 fingerprint. There is no cleartext or development
 * alternative.
 */
internal object AppNetwork {
    /** The pinned public servers. */
    val servers: List<ServerFingerprint> get() = TrustedFingerprints.ALL_NODES

    /** Connection factory used by the application: pinned TLS only. */
    fun connectionFactory(): ConnectionFactory = TlsConnectionFactory()

    /**
     * Same pinned TLS path with short timeouts, for the launch-time speed
     * measurement only.
     */
    fun probeConnectionFactory(): ConnectionFactory =
        TlsConnectionFactory(connectTimeoutMs = 3_000, readTimeoutMs = 3_000)
}
