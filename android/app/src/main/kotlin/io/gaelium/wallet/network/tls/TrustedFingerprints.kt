package io.gaelium.wallet.network.tls

/**
 * A server endpoint paired with the SHA-256 fingerprint of its TLS
 * certificate. Used by [PinnedTrustManager] to verify that the remote
 * peer presents the expected certificate (certificate pinning).
 */
data class ServerFingerprint(
    val host: String,
    val port: Int,
    val sha256: ByteArray,
) {
    init {
        require(sha256.size == 32) {
            "SHA-256 fingerprint must be exactly 32 bytes, got ${sha256.size}"
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ServerFingerprint) return false
        return host == other.host && port == other.port && sha256.contentEquals(other.sha256)
    }

    override fun hashCode(): Int {
        var result = host.hashCode()
        result = 31 * result + port
        result = 31 * result + sha256.contentHashCode()
        return result
    }

    override fun toString(): String = "$host:$port"
}

/**
 * Hardcoded SHA-256 certificate fingerprints of the three public
 * ElectrumX Gaelium servers. Generated 2026-07-18, self-signed RSA 4096.
 *
 * To update a fingerprint after a certificate rotation:
 *   echo | openssl s_client -connect HOST:50002 2>/dev/null \
 *       | openssl x509 -fingerprint -sha256 -noout
 */
object TrustedFingerprints {

    /** electrum1.gaelium.io:50002 — node1 (93.127.137.30), cert generated 2026-07-18. */
    const val NODE1_FP =
        "03:64:82:95:67:45:CB:F4:60:78:96:25:F6:F9:31:1E:98:B9:0A:7F:5C:92:45:E1:34:3F:AC:8E:02:40:E7:30"

    /** electrum2.gaelium.io:50002 — node2 (164.68.96.29), cert generated 2026-07-18. */
    const val NODE2_FP =
        "8D:0E:A2:11:9C:2F:BC:4E:3A:1D:B0:B3:65:FF:3E:E5:A8:41:7B:70:29:65:72:95:33:BB:91:52:1F:98:73:3E"

    /** electrum3.gaelium.io:50002 — node3 (85.17.192.33), cert generated 2026-07-18. */
    const val NODE3_FP =
        "3E:CF:8F:D5:0E:DE:CE:E0:B0:F7:56:02:D0:96:19:95:AA:A6:5A:AC:D4:D1:22:9E:4D:41:A3:10:F1:91:98:9D"

    /** All three public ElectrumX servers with pinned fingerprints. */
    val ALL_NODES: List<ServerFingerprint> = listOf(
        ServerFingerprint("electrum1.gaelium.io", 50002, hexStringToByteArray(NODE1_FP)),
        ServerFingerprint("electrum2.gaelium.io", 50002, hexStringToByteArray(NODE2_FP)),
        ServerFingerprint("electrum3.gaelium.io", 50002, hexStringToByteArray(NODE3_FP)),
    )

    /**
     * Parse a colon-separated hex string ("AA:BB:CC:...") into a [ByteArray].
     * Requires exactly 32 hex pairs (SHA-256 = 256 bits = 32 bytes).
     *
     * @throws IllegalArgumentException if the format is invalid or the
     *         length is not 32 bytes.
     */
    fun hexStringToByteArray(hex: String): ByteArray {
        val parts = hex.split(":")
        require(parts.size == 32) {
            "Expected 32 colon-separated hex pairs, got ${parts.size}"
        }
        return ByteArray(32) { i ->
            val part = parts[i]
            require(part.length == 2 && part.all { c -> c in '0'..'9' || c in 'A'..'F' || c in 'a'..'f' }) {
                "Invalid hex pair at index $i: \"$part\""
            }
            part.toInt(16).toByte()
        }
    }

    /**
     * Format a [ByteArray] as a colon-separated uppercase hex string.
     * Inverse of [hexStringToByteArray]. Useful for test assertions and
     * exception messages.
     */
    fun ByteArray.toHexColonString(): String =
        joinToString(":") { "%02X".format(it) }
}
