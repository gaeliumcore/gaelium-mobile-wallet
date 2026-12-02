package io.gaelium.wallet.ui.unlock

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.security.biometric.BiometricAuthResult
import io.gaelium.wallet.security.biometric.BiometricAuthenticator
import io.gaelium.wallet.security.biometric.BiometricOffReason
import io.gaelium.wallet.security.biometric.BiometricState
import io.gaelium.wallet.security.biometric.BiometricUnlock
import io.gaelium.wallet.security.biometric.BiometricUnlockOutcome
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.wallet.WalletException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class UnlockViewModel(
    private val walletStateHolder: WalletStateHolder,
    /** Biometric unlock, null where it does not exist (tests, older wiring). */
    private val biometric: BiometricUnlock? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow<UnlockUiState>(UnlockUiState.Idle)
    val uiState: StateFlow<UnlockUiState> = _uiState.asStateFlow()

    /** Whether the biometric button and prompt are offered, and a notice to show. */
    val biometricState: StateFlow<BiometricState>? = biometric?.state

    fun unlock(password: CharArray) {
        _uiState.value = UnlockUiState.Loading

        viewModelScope.launch {
            try {
                _uiState.value = unlockWithPassword(password)
            } finally {
                password.fill('\u0000')
            }
        }
    }

    /**
     * THE password unlock, shared by the password field and by biometrics:
     * a password decrypted by biometric unlock follows exactly this path.
     */
    private suspend fun unlockWithPassword(password: CharArray): UnlockUiState = try {
        // Note: WalletStateHolder.unlock() also zeroes the password in
        // its own finally block, but the callers zero it again to guarantee
        // cleanup even if the call never reaches WalletStateHolder.
        walletStateHolder.unlock(password)
        UnlockUiState.Success
    } catch (_: WalletException.DecryptionFailed) {
        UnlockUiState.Error(WRONG_PASSWORD_MESSAGE)
    } catch (_: WalletException.Corrupted) {
        UnlockUiState.Corrupted
    } catch (_: WalletException.NotFound) {
        UnlockUiState.Error("Wallet not found")
    } catch (_: Exception) {
        UnlockUiState.Error("Unlock failed")
    }

    /** A biometric prompt is open (the password field stays usable). */
    private var biometricBusy = false

    /** True when the biometric prompt can be offered now. */
    fun canUseBiometrics(): Boolean {
        val b = biometric ?: return false
        b.refresh()
        return b.state.value.enabled && b.state.value.available
    }

    /**
     * Unlock with biometrics: the prompt authenticates the Keystore Cipher,
     * which alone decrypts the password; that password goes through
     * [unlockWithPassword] and is wiped. Any failure leaves the password field.
     */
    fun unlockWithBiometrics(authenticator: BiometricAuthenticator) {
        val b = biometric ?: return
        if (biometricBusy || _uiState.value == UnlockUiState.Loading || _uiState.value == UnlockUiState.Success) return
        biometricBusy = true
        viewModelScope.launch {
            var unlocked: UnlockUiState? = null
            val outcome = try {
                b.unlock(authenticator) { password ->
                    // The password field stays usable while the prompt is open;
                    // only the unlock itself shows the progress. Already
                    // unlocked by the typed password: nothing more to do.
                    if (_uiState.value == UnlockUiState.Success) return@unlock
                    _uiState.value = UnlockUiState.Loading
                    unlocked = unlockWithPassword(password)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                BiometricUnlockOutcome.NotAuthenticated(BiometricAuthResult.Error(0))
            }
            biometricBusy = false
            val previous = _uiState.value
            _uiState.value = when (outcome) {
                BiometricUnlockOutcome.PasswordUsed -> {
                    val result = unlocked ?: UnlockUiState.Error("Unlock failed")
                    if (result is UnlockUiState.Error && result.message == WRONG_PASSWORD_MESSAGE) {
                        // The stored password no longer opens this wallet.
                        b.disableBecause(BiometricOffReason.PASSWORD_OUTDATED)
                        UnlockUiState.Idle
                    } else {
                        result
                    }
                }
                // A password typed meanwhile may already have unlocked: keep its result.
                BiometricUnlockOutcome.NotEnabled, BiometricUnlockOutcome.TurnedOff -> previous
                is BiometricUnlockOutcome.NotAuthenticated -> when (outcome.result) {
                    is BiometricAuthResult.Lockout -> UnlockUiState.Error(LOCKOUT_MESSAGE)
                    is BiometricAuthResult.Error -> UnlockUiState.Error(BIOMETRIC_ERROR_MESSAGE)
                    else -> previous
                }
            }
        }
    }

    companion object {
        internal const val WRONG_PASSWORD_MESSAGE = "Wrong password"
        internal const val LOCKOUT_MESSAGE = "Too many attempts. Unlock with your password."
        internal const val BIOMETRIC_ERROR_MESSAGE = "Biometric unlock is not available right now. Use your password."

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                UnlockViewModel(walletStateHolder = app.walletStateHolder, biometric = app.biometricUnlock)
            }
        }
    }
}
