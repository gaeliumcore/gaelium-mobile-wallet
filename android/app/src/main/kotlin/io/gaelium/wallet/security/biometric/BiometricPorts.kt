package io.gaelium.wallet.security.biometric

import javax.crypto.Cipher

/*
 * Biometric unlock. The Android Keystore and BiometricPrompt do not
 * run in JVM tests, so they sit behind these interfaces; all the logic around
 * them (BiometricUnlock) is plain Kotlin and unit-tested.
 */

/** Whether a STRONG (class 3) biometric is set up and usable on this phone. */
fun interface BiometricCapability {
    fun strongBiometricsAvailable(): Boolean

    /**
     * Compatible hardware, Android 10 or later, but nothing enrolled:
     * the option is shown greyed, with a hint.
     */
    fun needsEnrollment(): Boolean = false
}

/** How Settings shows "Unlock with biometrics". */
enum class BiometricSupport {
    /** Usable: the option works. */
    AVAILABLE,

    /** Compatible hardware, nothing enrolled: shown greyed with a hint. */
    NONE_ENROLLED,

    /** No compatible hardware, or before Android 10: hidden. */
    UNSUPPORTED;

    companion object {
        /**
         * [sdk] = Build.VERSION.SDK_INT, [code] = BiometricManager
         * canAuthenticate(BIOMETRIC_STRONG). Below API 29 nothing is shown
         * at all. BIOMETRIC_ERROR_NONE_ENROLLED (11) means the hardware is there.
         */
        fun of(sdk: Int, code: Int): BiometricSupport = when {
            sdk < MIN_SDK -> UNSUPPORTED
            code == CODE_SUCCESS -> AVAILABLE
            code == CODE_NONE_ENROLLED -> NONE_ENROLLED
            else -> UNSUPPORTED
        }

        /** Android 10. */
        const val MIN_SDK = 29

        /** androidx.biometric BiometricManager.BIOMETRIC_SUCCESS. */
        const val CODE_SUCCESS = 0

        /** androidx.biometric BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED. */
        const val CODE_NONE_ENROLLED = 11
    }
}

/** The key is permanently invalidated (biometrics or lock screen changed) or missing. */
class BiometricKeyInvalidated(cause: Throwable? = null) : Exception("Biometric key is no longer valid", cause)

/**
 * The AES-GCM key that protects the wallet password. It requires a strong
 * biometric authentication for EVERY use: a Cipher from here can only finish
 * its operation once BiometricPrompt has authenticated it (CryptoObject).
 */
interface BiometricKeyStore {
    /** Deletes any previous key, creates a new one and returns a Cipher in ENCRYPT mode on it. */
    fun newEncryptCipher(): Cipher

    /**
     * A Cipher in DECRYPT mode for [iv].
     * @throws BiometricKeyInvalidated if the key was invalidated or is missing
     */
    fun decryptCipher(iv: ByteArray): Cipher

    fun hasKey(): Boolean

    fun deleteKey()
}

/** Texts of one biometric prompt. */
data class BiometricPromptText(val title: String, val subtitle: String, val negativeButton: String)

sealed interface BiometricAuthResult {
    /** Authenticated: [cipher] is the very Cipher that was passed, now usable once. */
    class Success(val cipher: Cipher) : BiometricAuthResult
    /** The user chose the password (negative button). */
    data object UsePassword : BiometricAuthResult
    /** Dismissed or cancelled by the system. */
    data object Cancelled : BiometricAuthResult
    /** Too many attempts. */
    data class Lockout(val permanent: Boolean) : BiometricAuthResult
    /** Any other error of the prompt. */
    data class Error(val code: Int) : BiometricAuthResult
}

/** Shows the biometric prompt for [cipher] (as a CryptoObject). */
fun interface BiometricAuthenticator {
    suspend fun authenticate(cipher: Cipher, text: BiometricPromptText): BiometricAuthResult
}
