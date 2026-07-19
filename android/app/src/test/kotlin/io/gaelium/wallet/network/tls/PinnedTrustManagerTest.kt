package io.gaelium.wallet.network.tls

import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.MessageDigest
import java.security.Principal
import java.security.PublicKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Date

class PinnedTrustManagerTest {

    /**
     * Minimal [X509Certificate] stub that returns fixed [encodedBytes]
     * from [getEncoded]. All other methods throw or return defaults.
     * Sufficient for testing [PinnedTrustManager] which only reads
     * `chain[0].encoded`.
     */
    private class FakeCert(private val encodedBytes: ByteArray) : X509Certificate() {
        override fun getEncoded(): ByteArray = encodedBytes
        // Required abstract members — not used by PinnedTrustManager
        override fun toString(): String = "FakeCert"
        override fun getPublicKey(): PublicKey = throw UnsupportedOperationException()
        override fun verify(key: PublicKey?) = Unit
        override fun verify(key: PublicKey?, sigProvider: String?) = Unit
        override fun hasUnsupportedCriticalExtension(): Boolean = false
        override fun getCriticalExtensionOIDs(): MutableSet<String> = mutableSetOf()
        override fun getNonCriticalExtensionOIDs(): MutableSet<String> = mutableSetOf()
        override fun getExtensionValue(oid: String?): ByteArray? = null
        override fun checkValidity() = Unit
        override fun checkValidity(date: Date?) = Unit
        override fun getVersion(): Int = 3
        override fun getSerialNumber(): BigInteger = BigInteger.ONE
        override fun getIssuerDN(): Principal = Principal { "CN=Test" }
        override fun getSubjectDN(): Principal = Principal { "CN=Test" }
        override fun getNotBefore(): Date = Date()
        override fun getNotAfter(): Date = Date(System.currentTimeMillis() + 86400000)
        override fun getTBSCertificate(): ByteArray = encodedBytes
        override fun getSignature(): ByteArray = ByteArray(0)
        override fun getSigAlgName(): String = "SHA256withRSA"
        override fun getSigAlgOID(): String = "1.2.840.113549.1.1.11"
        override fun getSigAlgParams(): ByteArray? = null
        override fun getIssuerUniqueID(): BooleanArray? = null
        override fun getSubjectUniqueID(): BooleanArray? = null
        override fun getKeyUsage(): BooleanArray? = null
        override fun getBasicConstraints(): Int = -1
    }

    /** Fixed "certificate" bytes and their known SHA-256 digest. */
    private val certBytes = "gaelium-test-cert-content-12345678".toByteArray()
    private val certFingerprint: ByteArray =
        MessageDigest.getInstance("SHA-256").digest(certBytes)

    @Test
    fun `matching fingerprint accepted`() {
        val tm = PinnedTrustManager(certFingerprint)
        // Should not throw
        tm.checkServerTrusted(arrayOf(FakeCert(certBytes)), "RSA")
    }

    @Test
    fun `mismatched fingerprint rejected`() {
        val wrongFingerprint = ByteArray(32) { 0xFF.toByte() }
        val tm = PinnedTrustManager(wrongFingerprint)
        val ex = assertThrows(FingerprintMismatchException::class.java) {
            tm.checkServerTrusted(arrayOf(FakeCert(certBytes)), "RSA")
        }
        assertTrue(ex.message!!.contains("pinning failed"))
    }

    @Test
    fun `FingerprintMismatchException contains expected and actual`() {
        val wrongFingerprint = ByteArray(32) { 0xAA.toByte() }
        val tm = PinnedTrustManager(wrongFingerprint)
        val ex = assertThrows(FingerprintMismatchException::class.java) {
            tm.checkServerTrusted(arrayOf(FakeCert(certBytes)), "RSA")
        }
        assertTrue("expected in message", ex.expected.contains("AA:AA"))
        assertTrue("actual in message", ex.actual.isNotEmpty())
    }

    @Test
    fun `empty chain rejected`() {
        val tm = PinnedTrustManager(ByteArray(32))
        assertThrows(CertificateException::class.java) {
            tm.checkServerTrusted(emptyArray(), "RSA")
        }
    }

    @Test
    fun `checkClientTrusted always throws`() {
        val tm = PinnedTrustManager(ByteArray(32))
        assertThrows(UnsupportedOperationException::class.java) {
            tm.checkClientTrusted(emptyArray(), "RSA")
        }
    }

    @Test
    fun `getAcceptedIssuers returns empty array`() {
        val tm = PinnedTrustManager(ByteArray(32))
        assertTrue(tm.acceptedIssuers.isEmpty())
    }

    @Test
    fun `constructor rejects wrong fingerprint size`() {
        assertThrows(IllegalArgumentException::class.java) {
            PinnedTrustManager(ByteArray(16))
        }
    }
}
