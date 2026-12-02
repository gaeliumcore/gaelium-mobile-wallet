package io.gaelium.wallet.electrum

import io.gaelium.wallet.BuildConfig
import io.gaelium.wallet.network.tls.TrustedFingerprints
import io.gaelium.wallet.network.tls.TrustedFingerprints.toHexColonString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Locks the network choice of the application: one path only,
 * pinned TLS to the three public servers, whatever the build variant.
 */
class AppNetworkTest {

    @Test
    fun `the application connection factory is the pinned TLS one`() {
        assertTrue(AppNetwork.connectionFactory() is TlsConnectionFactory)
    }

    @Test
    fun `the application servers are the three pinned public servers`() {
        val expected = listOf(
            "electrum1.gaelium.io:50002" to TrustedFingerprints.NODE1_FP,
            "electrum2.gaelium.io:50002" to TrustedFingerprints.NODE2_FP,
            "electrum3.gaelium.io:50002" to TrustedFingerprints.NODE3_FP,
        )
        val actual = AppNetwork.servers.map { "${it.host}:${it.port}" to it.sha256.toHexColonString() }
        assertEquals(expected, actual)
    }

    @Test
    fun `no build variant carries a cleartext development connection`() {
        val fields = BuildConfig::class.java.declaredFields.map { it.name }
        for (removed in listOf("USE_INSECURE_DEV_CONNECTION", "DEV_HOST", "DEV_PORT")) {
            assertFalse("BuildConfig.$removed must not exist", removed in fields)
        }
    }

    @Test
    fun `the cleartext connection factory no longer exists`() {
        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("io.gaelium.wallet.electrum.PlainConnectionFactory")
        }
    }
}
