package io.gaelium.wallet.network

/**
 * Debug-only Electrum connection configuration for the N1 LAN
 * development environment. This class is NOT compiled in release builds.
 *
 * Allows the wallet to connect to the local ElectrumX instance over
 * unencrypted TCP for rapid iteration without TLS certificate setup.
 */
object DebugElectrumConfig {
    /** N1 LAN IP address. */
    const val DEV_HOST = "192.168.0.110"

    /** Plain TCP Electrum port on N1. */
    const val DEV_PORT_CLEAR = 50001

    /** TLS Electrum port (if TLS is enabled on N1 in the future). */
    const val DEV_PORT_TLS = 50002

    /**
     * When true, [ElectrumClient][io.gaelium.wallet.electrum.ElectrumClient]
     * may use an insecure plain TCP connection to [DEV_HOST] instead of
     * the pinned TLS connection to public servers.
     */
    val useInsecureDevConnection: Boolean = true
}
