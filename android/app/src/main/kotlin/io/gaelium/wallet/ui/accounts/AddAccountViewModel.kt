package io.gaelium.wallet.ui.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.ui.common.zeroAll
import io.gaelium.wallet.ui.scanqr.ScannedAddress
import io.gaelium.wallet.wallet.Wallet
import io.gaelium.wallet.wallet.WalletException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What "Add account" does. */
enum class AddAccountMode(val routeName: String) {
    /** A fresh key. */
    CREATE("create"),
    /** A WIF private key, pasted or scanned. */
    IMPORT("import");

    companion object {
        fun fromRouteName(name: String?): AddAccountMode? = entries.firstOrNull { it.routeName == name }
    }
}

sealed interface AddAccountUiState {
    data object Idle : AddAccountUiState
    data object Working : AddAccountUiState
    data class Error(val message: String) : AddAccountUiState
    /** One-shot: the screen goes back to the accounts list. */
    data class Added(val index: Int, val name: String) : AddAccountUiState
}

/** Short confirmation once an account was added and made active. */
fun addedAccountMessage(name: String): String = "$name is now the active account"

/**
 * The WIF as typed, pasted or scanned, reshaped like a scanned address
 * is: whitespace and an optional `gaelium:` prefix go, anything
 * after `?` goes. It never judges: the key check stays the only judge.
 */
fun normalizeWifInput(raw: String): String = ScannedAddress.clean(raw)

/**
 * ADDS an account to the open wallet, with the password OF THIS
 * WALLET. It calls only [WalletStateHolder.addAccount] and
 * [WalletStateHolder.addAccountFromWif]: it never creates, imports or
 * restores a wallet, so it can neither use nor issue a replacement
 * authorization, and nothing is ever replaced from here.
 */
class AddAccountViewModel(
    private val walletStateHolder: WalletStateHolder,
    val mode: AddAccountMode,
) : ViewModel() {

    private val _uiState = MutableStateFlow<AddAccountUiState>(AddAccountUiState.Idle)
    val uiState: StateFlow<AddAccountUiState> = _uiState.asStateFlow()

    /** Pre-filled in the name field, editable: the first free "Account N". */
    val suggestedName: String =
        (walletStateHolder.state.value as? io.gaelium.wallet.state.WalletState.Unlocked)
            ?.wallet?.firstFreeAccountName() ?: ""

    /**
     * @param name optional; blank gives the default "Account N"
     * @param wif the private key for [AddAccountMode.IMPORT] (zeroed), ignored otherwise
     * @param password the wallet's password (zeroed)
     */
    fun add(name: String, wif: CharArray, password: CharArray) {
        val trimmed = name.trim()
        val error = when {
            trimmed.length > Wallet.MAX_NAME_LENGTH -> NAME_TOO_LONG_MESSAGE
            mode == AddAccountMode.IMPORT && wif.isEmpty() -> EMPTY_KEY_MESSAGE
            password.isEmpty() -> EMPTY_PASSWORD_MESSAGE
            else -> null
        }
        if (error != null) {
            zeroAll(wif, password)
            _uiState.value = AddAccountUiState.Error(error)
            return
        }
        if (_uiState.value == AddAccountUiState.Working) {
            zeroAll(wif, password)
            return
        }
        _uiState.value = AddAccountUiState.Working
        val chosenName = trimmed.ifEmpty { null }
        viewModelScope.launch {
            try {
                val index = when (mode) {
                    AddAccountMode.CREATE -> walletStateHolder.addAccount(password, chosenName)
                    AddAccountMode.IMPORT -> walletStateHolder.addAccountFromWif(wif, password, chosenName)
                }
                // The account just added becomes the active one.
                walletStateHolder.selectAccount(index)
                val added = (walletStateHolder.state.value as? io.gaelium.wallet.state.WalletState.Unlocked)
                    ?.wallet?.accountName(index)
                _uiState.value = AddAccountUiState.Added(index, added ?: chosenName ?: Wallet.defaultAccountName(index + 1))
            } catch (_: WalletException.DecryptionFailed) {
                _uiState.value = AddAccountUiState.Error(WRONG_PASSWORD_MESSAGE)
            } catch (e: WalletException.AccountLimitReached) {
                _uiState.value = AddAccountUiState.Error(e.message ?: LIMIT_MESSAGE)
            } catch (e: WalletException.DuplicateAccount) {
                _uiState.value = AddAccountUiState.Error(e.message ?: FAILED_MESSAGE)
            } catch (_: IllegalArgumentException) {
                // The name was checked above: here, the key is not a Gaelium WIF.
                _uiState.value = AddAccountUiState.Error(
                    if (mode == AddAccountMode.IMPORT) INVALID_KEY_MESSAGE else FAILED_MESSAGE,
                )
            } catch (_: Exception) {
                _uiState.value = AddAccountUiState.Error(FAILED_MESSAGE)
            } finally {
                zeroAll(wif, password)
            }
        }
    }

    companion object {
        internal const val WRONG_PASSWORD_MESSAGE = "Wrong password"
        internal const val LIMIT_MESSAGE = "A wallet holds at most ${Wallet.MAX_KEYS} accounts"
        internal const val NAME_TOO_LONG_MESSAGE = "Account name is longer than ${Wallet.MAX_NAME_LENGTH} characters"
        internal const val EMPTY_KEY_MESSAGE = "Private key cannot be empty"
        internal const val EMPTY_PASSWORD_MESSAGE = "Enter the wallet password"
        internal const val INVALID_KEY_MESSAGE = "Invalid private key"
        internal const val FAILED_MESSAGE = "The account could not be added. Nothing was changed."

        fun factory(mode: AddAccountMode): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                AddAccountViewModel(walletStateHolder = app.walletStateHolder, mode = mode)
            }
        }
    }
}
