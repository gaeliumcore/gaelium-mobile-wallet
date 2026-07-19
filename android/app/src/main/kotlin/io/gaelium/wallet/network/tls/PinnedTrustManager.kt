package io.gaelium.wallet.network.tls

import io.gaelium.wallet.network.tls.TrustedFingerprints.toHexColonString
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.X509TrustManager

/**
 * [X509TrustManager] that validates the server certificate by comparing
 * its SHA-256 fingerprint against a pinned value.
 *
 * Comparison uses [MessageDigest.isEqual] which is constant-time,
 * preventing timing side-channel attacks on the fingerprint value.
 *
 * This replaces the default system trust chain: the server certificate
 * does NOT need to be signed by a public CA. Only the exact fingerprint
 * match matters.
 */
class PinnedTrustManager(
    private val expectedFingerprint: ByteArray,
) : X509TrustManager {

    init {
        require(expectedFingerprint.size == 32) {
            "Expected SHA-256 fingerprint (32 bytes), got ${expectedFingerprint.size}"
        }
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
        if (chain.isEmpty()) {
            throw CertificateException("Empty certificate chain")
        }
        val leaf = chain[0]
        val actual = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
        if (!MessageDigest.isEqual(actual, expectedFingerprint)) {
            throw FingerprintMismatchException(
                expected = expectedFingerprint.toHexColonString(),
                actual = actual.toHexColonString(),
            )
        }
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) {
        throw UnsupportedOperationException("Client certificate validation not supported")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/**
 * Thrown when the server certificate fingerprint does not match the
 * pinned value. The [expected] and [actual] fingerprints are included
 * in the message to aid debugging after a certificate rotation.
 */
class FingerprintMismatchException(
    val expected: String,
    val actual: String,
) : CertificateException(
    "Certificate fingerprint pinning failed: expected $expected, got $actual"
)
