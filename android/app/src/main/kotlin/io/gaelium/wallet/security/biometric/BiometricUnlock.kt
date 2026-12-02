package io.gaelium.wallet.security.biometric

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import javax.crypto.Cipher

/** What Settings and the unlock screen show. */
data class BiometricState(
    /** A strong biometric is set up: the option is shown. */
    val available: Boolean,
    /** The option is on (key and encrypted password present). */
    val enabled: Boolean,
    /** A message to show once (the option turned itself off), or null. */
    val notice: String? = null,
    /** Compatible hardware but nothing enrolled: shown greyed with a hint. */
    val needsEnrollment: Boolean = false,
)

/** Why the option was turned off without the user asking. */
enum class BiometricOffReason { KEY_INVALIDATED, DECRYPTION_FAILED, PASSWORD_OUTDATED, WALLET_REPLACED }

sealed interface EnableResult {
    data object Enabled : EnableResult
    data object WrongPassword : EnableResult
    data object NotAvailable : EnableResult
    /** The prompt was cancelled or failed: nothing is stored. */
    data class NotAuthenticated(val result: BiometricAuthResult) : EnableResult
    data object Failed : EnableResult
}

sealed interface BiometricUnlockOutcome {
    /** The decrypted password was handed to the normal unlock path. */
    data object PasswordUsed : BiometricUnlockOutcome
    data object NotEnabled : BiometricUnlockOutcome
    /** The option turned itself off; [BiometricState.notice] says why. */
    data object TurnedOff : BiometricUnlockOutcome
    /** Prompt cancelled, password chosen, lockout or error: the password field remains. */
    data class NotAuthenticated(val result: BiometricAuthResult) : BiometricUnlockOutcome
}

/**
 * Biometric unlock, the OWASP MASTG model (BEST-0036/0037): the
 * WALLET PASSWORD is encrypted by an Android Keystore AES-GCM key that needs
 * a strong biometric authentication for every use, and is decrypted ONLY by
 * the Cipher that BiometricPrompt authenticated ([unlock]). The decrypted
 * password goes to the normal password unlock and is wiped right after; it is
 * kept nowhere. Biometrics replace the password for UNLOCKING only: every
 * sensitive action still decrypts the wallet file with a password typed by
 * the user, and nothing here can answer for it.
 *
 * @param verifyPassword checks a password against the stored wallet (zeroes its argument)
 */
class BiometricUnlock(
    private val capability: BiometricCapability,
    private val keyStore: BiometricKeyStore,
    private val secretFile: BiometricSecretFile,
    private val verifyPassword: suspend (CharArray) -> Boolean,
) {
    private val _state = MutableStateFlow(BiometricState(available = false, enabled = false))
    val state: StateFlow<BiometricState> = _state.asStateFlow()

    init {
        refresh()
    }

    /**
     * Re-reads availability and whether the option is on. Keeps a pending notice.
     *
     * When the option is on but its key can no longer work (no strong
     * biometric enrolled any more, key missing, or permanently invalidated
     * because the fingerprints were removed or changed), the option is turned
     * OFF FOR GOOD here: key and encrypted password deleted, as by
     * [disableBecause]. Every path reads the state through this method
     * (Settings, the unlock screen, the return to the foreground), so all of
     * them see the same Off. A fingerprint enrolled later never turns it back
     * on: only [enable], with the wallet password, does.
     *
     * @return true if the option was turned off by this call
     */
    fun refresh(): Boolean {
        val reason = unusableReason()
        if (reason != null) {
            disableBecause(reason)
            return true
        }
        publish()
        return false
    }

    /**
     * Why the stored secret can no longer be used, or null (option off, or
     * still usable). Opening the Cipher needs no authentication (that comes
     * with the prompt), but the Keystore refuses it for an invalidated key.
     * A key without a secret is NOT cleaned here: that is the moment between
     * key creation and the save in [enable].
     */
    private fun unusableReason(): BiometricOffReason? {
        if (!secretFile.exists()) return null
        if (capability.needsEnrollment() || !keyStore.hasKey()) return BiometricOffReason.KEY_INVALIDATED
        val (iv, _) = secretFile.load() ?: return BiometricOffReason.DECRYPTION_FAILED
        return try {
            keyStore.decryptCipher(iv)
            null
        } catch (_: BiometricKeyInvalidated) {
            BiometricOffReason.KEY_INVALIDATED
        } catch (_: Exception) {
            // Anything else may be passing (Keystore busy): the unlock decides.
            null
        }
    }

    /** Publishes the stored state as it is. */
    private fun publish() {
        val enabled = secretFile.exists() && keyStore.hasKey()
        _state.value = BiometricState(
            available = capability.strongBiometricsAvailable(),
            enabled = enabled,
            needsEnrollment = capability.needsEnrollment(),
            notice = _state.value.notice,
        )
    }

    /** The notice was shown. */
    fun clearNotice() {
        _state.value = _state.value.copy(notice = null)
    }

    /**
     * Turns the option on. The WALLET password is checked first (a wrong one
     * stores nothing), then encrypted by a new key after a biometric
     * authentication. [password] is zeroed.
     */
    suspend fun enable(password: CharArray, authenticator: BiometricAuthenticator): EnableResult {
        val forCheck = password.copyOf()
        var plain: ByteArray? = null
        try {
            if (!capability.strongBiometricsAvailable()) return EnableResult.NotAvailable
            if (!verifyPassword(forCheck)) return EnableResult.WrongPassword
            val cipher = keyStore.newEncryptCipher()
            val result = authenticator.authenticate(cipher, ENABLE_PROMPT)
            if (result !is BiometricAuthResult.Success || result.cipher !== cipher) {
                keyStore.deleteKey()
                return EnableResult.NotAuthenticated(result)
            }
            plain = encodeUtf8(password)
            val ciphertext = result.cipher.doFinal(plain)
            secretFile.save(result.cipher.iv, ciphertext)
            _state.value = _state.value.copy(notice = null)
            return EnableResult.Enabled
        } catch (e: CancellationException) {
            keyStore.deleteKey()
            throw e
        } catch (_: Exception) {
            keyStore.deleteKey()
            secretFile.delete()
            return EnableResult.Failed
        } finally {
            plain?.fill(0)
            forCheck.fill('\u0000')
            password.fill('\u0000')
            publish()
        }
    }

    /** Turns the option off (asks for nothing): key and encrypted password deleted. */
    fun disable() {
        keyStore.deleteKey()
        secretFile.delete()
        publish()
    }

    /** Turns the option off by itself, with a message if it was on. */
    fun disableBecause(reason: BiometricOffReason) {
        val wasOn = secretFile.exists() || keyStore.hasKey()
        keyStore.deleteKey()
        secretFile.delete()
        publish()
        if (wasOn) _state.value = _state.value.copy(notice = noticeFor(reason))
    }

    /**
     * Biometric unlock: the encrypted password is decrypted by the Cipher the
     * prompt authenticated, handed to [unlockWithPassword] (the normal password
     * unlock), and wiped right after, whatever happens. This is the ONLY place
     * where it is decrypted.
     */
    suspend fun unlock(
        authenticator: BiometricAuthenticator,
        unlockWithPassword: suspend (CharArray) -> Unit,
    ): BiometricUnlockOutcome {
        if (refresh()) return BiometricUnlockOutcome.TurnedOff
        if (!_state.value.enabled) return BiometricUnlockOutcome.NotEnabled
        if (!_state.value.available) {
            // Not usable right now (sensor busy, none enrolled...): the password.
            // A real invalidation is detected by the key itself below, next time.
            return BiometricUnlockOutcome.NotAuthenticated(BiometricAuthResult.Error(ERROR_UNAVAILABLE))
        }
        val stored = secretFile.load() ?: run {
            disableBecause(BiometricOffReason.DECRYPTION_FAILED)
            return BiometricUnlockOutcome.TurnedOff
        }
        val (iv, ciphertext) = stored
        val cipher = try {
            keyStore.decryptCipher(iv)
        } catch (_: BiometricKeyInvalidated) {
            disableBecause(BiometricOffReason.KEY_INVALIDATED)
            return BiometricUnlockOutcome.TurnedOff
        } catch (_: Exception) {
            disableBecause(BiometricOffReason.DECRYPTION_FAILED)
            return BiometricUnlockOutcome.TurnedOff
        }
        val result = authenticator.authenticate(cipher, UNLOCK_PROMPT)
        if (result !is BiometricAuthResult.Success) return BiometricUnlockOutcome.NotAuthenticated(result)
        if (result.cipher !== cipher) {
            // Only the Cipher this call created and the prompt authenticated may decrypt.
            return BiometricUnlockOutcome.NotAuthenticated(BiometricAuthResult.Error(ERROR_FOREIGN_CIPHER))
        }
        var plain: ByteArray? = null
        val password = try {
            plain = result.cipher.doFinal(ciphertext)
            decodeUtf8(plain)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            disableBecause(BiometricOffReason.DECRYPTION_FAILED)
            return BiometricUnlockOutcome.TurnedOff
        } finally {
            plain?.fill(0)
        }
        try {
            unlockWithPassword(password)
        } finally {
            password.fill('\u0000')
        }
        return BiometricUnlockOutcome.PasswordUsed
    }

    companion object {
        /** Error code for a Success that carries another Cipher than the one passed. */
        const val ERROR_FOREIGN_CIPHER = -1001

        /** Error code when no strong biometric is usable at the moment. */
        const val ERROR_UNAVAILABLE = -1002

        val UNLOCK_PROMPT = BiometricPromptText(
            title = "Unlock wallet",
            subtitle = "Use your fingerprint or face",
            negativeButton = "Use password",
        )
        val ENABLE_PROMPT = BiometricPromptText(
            title = "Turn on biometric unlock",
            subtitle = "Use your fingerprint or face",
            negativeButton = "Cancel",
        )

        fun noticeFor(reason: BiometricOffReason): String = when (reason) {
            BiometricOffReason.KEY_INVALIDATED ->
                "The biometrics on this phone changed, so biometric unlock was turned off. " +
                    "Unlock with your password, then turn it on again in Settings."
            BiometricOffReason.DECRYPTION_FAILED, BiometricOffReason.PASSWORD_OUTDATED ->
                "Biometric unlock was turned off. Unlock with your password, then turn it on again in Settings."
            BiometricOffReason.WALLET_REPLACED ->
                "Biometric unlock was turned off because the wallet changed. Turn it on again in Settings."
        }

        /** UTF-8 bytes of [chars] without an intermediate String; the buffer is wiped. */
        internal fun encodeUtf8(chars: CharArray): ByteArray {
            val buffer: ByteBuffer = Charsets.UTF_8.newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .encode(CharBuffer.wrap(chars))
            val out = ByteArray(buffer.remaining())
            buffer.get(out)
            if (buffer.hasArray()) buffer.array().fill(0)
            return out
        }

        /** Characters of UTF-8 [bytes] without an intermediate String; the buffer is wiped. */
        internal fun decodeUtf8(bytes: ByteArray): CharArray {
            val buffer: CharBuffer = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
            val out = CharArray(buffer.remaining())
            buffer.get(out)
            if (buffer.hasArray()) buffer.array().fill('\u0000')
            return out
        }
    }
}
