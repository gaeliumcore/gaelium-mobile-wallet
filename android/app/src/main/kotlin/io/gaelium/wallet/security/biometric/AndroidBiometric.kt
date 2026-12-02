package io.gaelium.wallet.security.biometric

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.suspendCancellableCoroutine
import java.security.InvalidKeyException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.resume

/**
 * Strong (class 3) biometrics only, and only from Android 10 (API 29): below
 * it, androidx.biometric 1.1.0 may show its own fingerprint dialog, built
 * with AppCompat, which this app's theme does not provide.
 */
class AndroidBiometricCapability(private val context: Context) : BiometricCapability {
    private fun support(): BiometricSupport =
        if (Build.VERSION.SDK_INT < MIN_SDK) {
            BiometricSupport.UNSUPPORTED
        } else {
            BiometricSupport.of(Build.VERSION.SDK_INT, BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG))
        }

    override fun strongBiometricsAvailable(): Boolean = support() == BiometricSupport.AVAILABLE

    override fun needsEnrollment(): Boolean = support() == BiometricSupport.NONE_ENROLLED

    companion object {
        const val MIN_SDK = Build.VERSION_CODES.Q
    }
}

/**
 * AES-256-GCM key in the Android Keystore: authentication required for EVERY
 * use, strong biometrics only, invalidated when a biometric is enrolled or
 * removed. Never exported (Keystore keys do not leave the phone).
 */
class AndroidBiometricKeyStore : BiometricKeyStore {

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    override fun newEncryptCipher(): Cipher {
        deleteKey()
        val builder = KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Every use (timeout 0), strong biometrics only.
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else {
            // Before API 30: -1 means authentication for every use of the key.
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(builder.build())
        val key = generator.generateKey()
        return Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }
    }

    override fun decryptCipher(iv: ByteArray): Cipher {
        val key = try {
            keyStore().getKey(KEY_ALIAS, null) as? SecretKey
        } catch (e: Exception) {
            throw BiometricKeyInvalidated(e)
        } ?: throw BiometricKeyInvalidated()
        return try {
            Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv)) }
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw BiometricKeyInvalidated(e)
        } catch (e: InvalidKeyException) {
            throw BiometricKeyInvalidated(e)
        }
    }

    override fun hasKey(): Boolean = try {
        keyStore().containsAlias(KEY_ALIAS)
    } catch (_: Exception) {
        false
    }

    override fun deleteKey() {
        try {
            keyStore().deleteEntry(KEY_ALIAS)
        } catch (_: Exception) {
            // Nothing to delete.
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "gaelium_biometric_unlock_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}

/**
 * BiometricPrompt with the Cipher as CryptoObject, strong biometrics only, no
 * device credential (a negative button sends back to the password).
 */
class AndroidBiometricAuthenticator(private val activity: FragmentActivity) : BiometricAuthenticator {

    override suspend fun authenticate(cipher: Cipher, text: BiometricPromptText): BiometricAuthResult =
        suspendCancellableCoroutine { continuation ->
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val authenticated = result.cryptoObject?.cipher
                    val outcome = if (authenticated != null) {
                        BiometricAuthResult.Success(authenticated)
                    } else {
                        BiometricAuthResult.Error(BiometricUnlock.ERROR_FOREIGN_CIPHER)
                    }
                    if (continuation.isActive) continuation.resume(outcome)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    val outcome = when (errorCode) {
                        BiometricPrompt.ERROR_NEGATIVE_BUTTON -> BiometricAuthResult.UsePassword
                        BiometricPrompt.ERROR_USER_CANCELED, BiometricPrompt.ERROR_CANCELED -> BiometricAuthResult.Cancelled
                        BiometricPrompt.ERROR_LOCKOUT -> BiometricAuthResult.Lockout(permanent = false)
                        BiometricPrompt.ERROR_LOCKOUT_PERMANENT -> BiometricAuthResult.Lockout(permanent = true)
                        else -> BiometricAuthResult.Error(errorCode)
                    }
                    if (continuation.isActive) continuation.resume(outcome)
                }
                // onAuthenticationFailed: a finger not recognised; the prompt stays open.
            }
            val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(text.title)
                .setSubtitle(text.subtitle)
                .setNegativeButtonText(text.negativeButton)
                .setAllowedAuthenticators(BIOMETRIC_STRONG)
                .build()
            prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
            continuation.invokeOnCancellation { prompt.cancelAuthentication() }
        }
}
