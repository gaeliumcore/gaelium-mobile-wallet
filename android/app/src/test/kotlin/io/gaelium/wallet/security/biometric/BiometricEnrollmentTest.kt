package io.gaelium.wallet.security.biometric

import io.gaelium.wallet.ui.settings.BiometricRow
import io.gaelium.wallet.ui.settings.BiometricSettingsViewModel
import io.gaelium.wallet.ui.settings.biometricRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.Cipher

/**
 * Compatible hardware with no fingerprint enrolled shows
 * the option greyed with a hint; no compatible hardware, or before
 * Android 10, hides it as before.
 */
class BiometricEnrollmentTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val noKey = object : BiometricKeyStore {
        override fun newEncryptCipher(): Cipher = throw UnsupportedOperationException()
        override fun decryptCipher(iv: ByteArray): Cipher = throw BiometricKeyInvalidated()
        override fun hasKey() = false
        override fun deleteKey() {}
    }

    private fun stateWith(support: BiometricSupport): BiometricState {
        val capability = object : BiometricCapability {
            override fun strongBiometricsAvailable() = support == BiometricSupport.AVAILABLE
            override fun needsEnrollment() = support == BiometricSupport.NONE_ENROLLED
        }
        return BiometricUnlock(capability, noKey, BiometricSecretFile(tmp.root)) { false }.state.value
    }

    @Test
    fun `canAuthenticate codes and Android versions map to the three cases`() {
        // BiometricManager: 0 SUCCESS, 11 NONE_ENROLLED, 12 NO_HARDWARE, 1 HW_UNAVAILABLE, 15 SECURITY_UPDATE_REQUIRED.
        assertEquals(BiometricSupport.AVAILABLE, BiometricSupport.of(29, 0))
        assertEquals(BiometricSupport.NONE_ENROLLED, BiometricSupport.of(35, 11))
        assertEquals(BiometricSupport.UNSUPPORTED, BiometricSupport.of(35, 12))
        assertEquals(BiometricSupport.UNSUPPORTED, BiometricSupport.of(35, 1))
        assertEquals(BiometricSupport.UNSUPPORTED, BiometricSupport.of(35, 15))
        // Before Android 10 nothing is shown, enrolled or not.
        assertEquals(BiometricSupport.UNSUPPORTED, BiometricSupport.of(28, 0))
        assertEquals(BiometricSupport.UNSUPPORTED, BiometricSupport.of(28, 11))
    }

    @Test
    fun `a usable fingerprint shows the option active`() {
        val state = stateWith(BiometricSupport.AVAILABLE)
        assertTrue(state.available)
        assertEquals(BiometricRow.ACTIVE, biometricRow(state))
    }

    @Test
    fun `hardware without a fingerprint shows the option greyed with the hint`() {
        val state = stateWith(BiometricSupport.NONE_ENROLLED)
        assertFalse("cannot be turned on", state.available)
        assertEquals(BiometricRow.GREYED, biometricRow(state))
        assertEquals("Add a fingerprint in your phone settings to use this.", BiometricSettingsViewModel.ENROLL_HINT)
    }

    @Test
    fun `no compatible hardware hides the option`() {
        val state = stateWith(BiometricSupport.UNSUPPORTED)
        assertEquals(BiometricRow.HIDDEN, biometricRow(state))
    }

    @Test
    fun `a greyed option cannot be turned on`() {
        val capability = object : BiometricCapability {
            override fun strongBiometricsAvailable() = false
            override fun needsEnrollment() = true
        }
        val unlock = BiometricUnlock(capability, noKey, BiometricSecretFile(tmp.root)) { true }
        val vm = BiometricSettingsViewModel(unlock)
        vm.startEnable()
        assertEquals(io.gaelium.wallet.ui.settings.BiometricEnableFlow.None, vm.flow.value)
    }
}
