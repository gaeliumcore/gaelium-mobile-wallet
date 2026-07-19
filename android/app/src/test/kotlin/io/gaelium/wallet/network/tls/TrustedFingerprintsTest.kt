package io.gaelium.wallet.network.tls

import io.gaelium.wallet.network.tls.TrustedFingerprints.toHexColonString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TrustedFingerprintsTest {

    @Test
    fun `ALL_NODES contains 3 servers`() {
        assertEquals(3, TrustedFingerprints.ALL_NODES.size)
    }

    @Test
    fun `each fingerprint parses to 32 bytes`() {
        TrustedFingerprints.ALL_NODES.forEach { server ->
            assertEquals("${server.host} sha256 size", 32, server.sha256.size)
        }
    }

    @Test
    fun `node1 host is electrum1_gaelium_io`() {
        assertEquals("electrum1.gaelium.io", TrustedFingerprints.ALL_NODES[0].host)
    }

    @Test
    fun `node2 host is electrum2_gaelium_io`() {
        assertEquals("electrum2.gaelium.io", TrustedFingerprints.ALL_NODES[1].host)
    }

    @Test
    fun `node3 host is electrum3_gaelium_io`() {
        assertEquals("electrum3.gaelium.io", TrustedFingerprints.ALL_NODES[2].host)
    }

    @Test
    fun `port 50002 for all nodes`() {
        TrustedFingerprints.ALL_NODES.forEach { server ->
            assertEquals("${server.host} port", 50002, server.port)
        }
    }

    @Test
    fun `hexStringToByteArray round-trip with NODE1_FP`() {
        val bytes = TrustedFingerprints.hexStringToByteArray(TrustedFingerprints.NODE1_FP)
        assertEquals(TrustedFingerprints.NODE1_FP, bytes.toHexColonString())
    }

    @Test
    fun `hexStringToByteArray round-trip with NODE2_FP`() {
        val bytes = TrustedFingerprints.hexStringToByteArray(TrustedFingerprints.NODE2_FP)
        assertEquals(TrustedFingerprints.NODE2_FP, bytes.toHexColonString())
    }

    @Test
    fun `hexStringToByteArray round-trip with NODE3_FP`() {
        val bytes = TrustedFingerprints.hexStringToByteArray(TrustedFingerprints.NODE3_FP)
        assertEquals(TrustedFingerprints.NODE3_FP, bytes.toHexColonString())
    }

    @Test
    fun `hexStringToByteArray rejects invalid hex chars`() {
        val bad = "ZZ:" + "00:".repeat(30) + "00"
        assertThrows(IllegalArgumentException::class.java) {
            TrustedFingerprints.hexStringToByteArray(bad)
        }
    }

    @Test
    fun `hexStringToByteArray rejects wrong length (too short)`() {
        assertThrows(IllegalArgumentException::class.java) {
            TrustedFingerprints.hexStringToByteArray("AA:BB")
        }
    }

    @Test
    fun `hexStringToByteArray rejects wrong length (too long)`() {
        val tooLong = ("AA:" .repeat(33)).trimEnd(':')
        assertThrows(IllegalArgumentException::class.java) {
            TrustedFingerprints.hexStringToByteArray(tooLong)
        }
    }

    @Test
    fun `hexStringToByteArray accepts lowercase hex`() {
        val lower = TrustedFingerprints.NODE1_FP.lowercase()
        val bytes = TrustedFingerprints.hexStringToByteArray(lower)
        assertArrayEquals(
            TrustedFingerprints.hexStringToByteArray(TrustedFingerprints.NODE1_FP),
            bytes,
        )
    }

    @Test
    fun `ServerFingerprint equals uses contentEquals for sha256`() {
        val a = ServerFingerprint("host", 50002, ByteArray(32) { it.toByte() })
        val b = ServerFingerprint("host", 50002, ByteArray(32) { it.toByte() })
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
    }
}
