package io.gaelium.wallet.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.security.biometric.BiometricAuthenticator
import io.gaelium.wallet.security.biometric.BiometricState
import io.gaelium.wallet.security.biometric.BiometricUnlock
import io.gaelium.wallet.security.biometric.EnableResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** How the option appears in Settings. */
enum class BiometricRow { HIDDEN, GREYED, ACTIVE }

/**
 * Usable: active. Compatible hardware with nothing enrolled (Android 10+):
 * greyed, with [BiometricSettingsViewModel.ENROLL_HINT]. Otherwise hidden.
 */
fun biometricRow(state: io.gaelium.wallet.security.biometric.BiometricState): BiometricRow = when {
    state.available -> BiometricRow.ACTIVE
    state.needsEnrollment -> BiometricRow.GREYED
    else -> BiometricRow.HIDDEN
}

/** Turning biometric unlock on: the wallet password, then the prompt. */
sealed interface BiometricEnableFlow {
    data object None : BiometricEnableFlow
    data class AskPassword(val error: String? = null) : BiometricEnableFlow
    data object Working : BiometricEnableFlow
}

/**
 * Settings > "Unlock with biometrics". Shown only when a strong
 * biometric is set up. Turning it on asks for the wallet password; turning
 * it off asks for nothing.
 */
class BiometricSettingsViewModel(private val biometric: BiometricUnlock) : ViewModel() {

    val state: StateFlow<BiometricState> = biometric.state

    private val _flow = MutableStateFlow<BiometricEnableFlow>(BiometricEnableFlow.None)
    val flow: StateFlow<BiometricEnableFlow> = _flow.asStateFlow()

    /** One line under the option after an action, or null. */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        biometric.refresh()
    }

    /** Availability read again (back from the phone settings). */
    fun refresh() {
        biometric.refresh()
    }

    /** The switch was turned on: ask for the wallet password. */
    fun startEnable() {
        if (!biometric.state.value.available || biometric.state.value.enabled) return
        _message.value = null
        _flow.value = BiometricEnableFlow.AskPassword()
    }

    fun cancelEnable() {
        if (_flow.value != BiometricEnableFlow.Working) _flow.value = BiometricEnableFlow.None
    }

    fun confirmEnable(password: CharArray, authenticator: BiometricAuthenticator) {
        if (_flow.value !is BiometricEnableFlow.AskPassword || password.isEmpty()) {
            password.fill('\u0000')
            return
        }
        _flow.value = BiometricEnableFlow.Working
        viewModelScope.launch {
            when (biometric.enable(password, authenticator)) {
                EnableResult.Enabled -> {
                    _flow.value = BiometricEnableFlow.None
                    _message.value = ENABLED_MESSAGE
                }
                EnableResult.WrongPassword -> _flow.value = BiometricEnableFlow.AskPassword(WRONG_PASSWORD_MESSAGE)
                is EnableResult.NotAuthenticated -> {
                    _flow.value = BiometricEnableFlow.None
                    _message.value = NOT_ENABLED_MESSAGE
                }
                EnableResult.NotAvailable, EnableResult.Failed -> {
                    _flow.value = BiometricEnableFlow.None
                    _message.value = FAILED_MESSAGE
                }
            }
        }
    }

    /** The switch was turned off: nothing to type. */
    fun disable() {
        biometric.disable()
        _message.value = DISABLED_MESSAGE
    }

    override fun onCleared() {
        super.onCleared()
        // The notice of an automatic turn-off was seen here.
        biometric.clearNotice()
    }

    companion object {
        internal const val TITLE = "Unlock with biometrics"
        internal const val EXPLANATION =
            "Your fingerprint or face opens the wallet. Keys, accounts and changes still need the password."
        internal const val ENROLL_HINT = "Add a fingerprint in your phone settings to use this."
        internal const val ON = "On"
        internal const val OFF = "Off"
        internal const val ENABLED_MESSAGE = "Biometric unlock is on."
        internal const val DISABLED_MESSAGE = "Biometric unlock is off."
        internal const val NOT_ENABLED_MESSAGE = "Biometric unlock was not turned on."
        internal const val FAILED_MESSAGE = "Biometric unlock could not be turned on."
        internal const val WRONG_PASSWORD_MESSAGE = "Wrong password"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                BiometricSettingsViewModel(app.biometricUnlock)
            }
        }
    }
}
