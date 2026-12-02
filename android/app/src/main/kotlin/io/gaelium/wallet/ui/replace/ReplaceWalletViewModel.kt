package io.gaelium.wallet.ui.replace

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.wallet.WalletException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the user wants to do once the replacement is confirmed. */
enum class ReplaceTarget(val routeName: String) {
    CREATE("create"),
    IMPORT("import"),
    RESTORE("restore");

    companion object {
        fun fromRouteName(name: String?): ReplaceTarget? = entries.firstOrNull { it.routeName == name }
    }
}

sealed interface ReplaceWalletUiState {
    /** First screen: red warning and the choices. */
    data object Warning : ReplaceWalletUiState

    /** Path (a): enter the current wallet's password. */
    data class EnterPassword(val error: String? = null) : ReplaceWalletUiState

    data object Verifying : ReplaceWalletUiState

    /** Path (b): stronger warning, then type REPLACE. */
    data class ForgotPassword(val error: String? = null) : ReplaceWalletUiState

    /** One-shot: confirmation done, the UI navigates to the target screen. */
    data object Authorized : ReplaceWalletUiState
}

/**
 * Replacement screen. The authorization itself is issued and enforced by
 * [WalletStateHolder]: this ViewModel only collects the user's proof
 * (current password, or the typed word REPLACE).
 */
class ReplaceWalletViewModel(
    private val walletStateHolder: WalletStateHolder,
) : ViewModel() {

    private val _uiState = MutableStateFlow<ReplaceWalletUiState>(
        // No stored wallet: nothing would be replaced, no confirmation needed.
        if (walletStateHolder.hasPersisted()) ReplaceWalletUiState.Warning else ReplaceWalletUiState.Authorized,
    )
    val uiState: StateFlow<ReplaceWalletUiState> = _uiState.asStateFlow()

    /**
     * True if an older copy (previous.wallet) is already kept: replacing the
     * current wallet will overwrite that older copy with the current one.
     */
    val olderCopyWillBeReplaced: Boolean = walletStateHolder.hasPreviousWallet()

    init {
        // Opening this screen always starts from scratch.
        walletStateHolder.clearReplacementAuthorization()
    }

    fun chooseKnownPassword() {
        _uiState.value = ReplaceWalletUiState.EnterPassword()
    }

    fun chooseForgotPassword() {
        _uiState.value = ReplaceWalletUiState.ForgotPassword()
    }

    fun backToWarning() {
        _uiState.value = ReplaceWalletUiState.Warning
    }

    /** Path (a). The password is zeroed by the holder. */
    fun submitCurrentPassword(password: CharArray) {
        if (password.isEmpty()) {
            _uiState.value = ReplaceWalletUiState.EnterPassword(EMPTY_PASSWORD_MESSAGE)
            return
        }
        _uiState.value = ReplaceWalletUiState.Verifying
        viewModelScope.launch {
            _uiState.value = try {
                walletStateHolder.authorizeReplacementWithPassword(password)
                ReplaceWalletUiState.Authorized
            } catch (_: WalletException.DecryptionFailed) {
                ReplaceWalletUiState.EnterPassword(WRONG_PASSWORD_MESSAGE)
            } catch (_: WalletException.Corrupted) {
                ReplaceWalletUiState.EnterPassword(CORRUPTED_MESSAGE)
            } catch (_: Exception) {
                ReplaceWalletUiState.EnterPassword(CHECK_FAILED_MESSAGE)
            }
        }
    }

    /** Path (b). Only the exact word REPLACE is accepted. */
    fun submitConfirmationWord(typed: String) {
        _uiState.value = if (walletStateHolder.authorizeReplacementWithConfirmationWord(typed)) {
            ReplaceWalletUiState.Authorized
        } else {
            ReplaceWalletUiState.ForgotPassword(WRONG_WORD_MESSAGE)
        }
    }

    companion object {
        internal const val EMPTY_PASSWORD_MESSAGE = "Enter the password of the current wallet."
        internal const val WRONG_PASSWORD_MESSAGE = "Wrong password. Nothing was replaced."
        internal const val CORRUPTED_MESSAGE =
            "The current wallet file is damaged, so its password cannot be checked. " +
                "Use \"I forgot my password\" to replace it."
        internal const val CHECK_FAILED_MESSAGE = "The password could not be checked. Nothing was replaced."
        internal const val WRONG_WORD_MESSAGE = "Type REPLACE in capital letters to confirm."
        internal const val OLDER_COPY_REPLACED_MESSAGE =
            "An older wallet copy is already kept on this phone. " +
                "It will be deleted and replaced by the current wallet."

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                ReplaceWalletViewModel(walletStateHolder = app.walletStateHolder)
            }
        }
    }
}
