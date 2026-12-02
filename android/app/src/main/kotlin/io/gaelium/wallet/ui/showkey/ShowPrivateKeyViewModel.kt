package io.gaelium.wallet.ui.showkey

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Generates a QR bitmap from a string. Injectable for JVM testing.
 */
fun interface QrBitmapEncoder {
    fun encode(content: String): Bitmap?
}

class ShowPrivateKeyViewModel(
    private val walletStateHolder: WalletStateHolder,
    private val qrEncoder: QrBitmapEncoder,
    /**
     * null: the ACTIVE account (Settings > Show private key).
     * An index: that account (the delete warning); the key is then
     * hidden on a lock or any change of the accounts, not on a change of
     * the active account.
     */
    private val targetAccount: Int? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow<ShowPrivateKeyUiState>(ShowPrivateKeyUiState.AuthRequired)
    val uiState: StateFlow<ShowPrivateKeyUiState> = _uiState.asStateFlow()

    private var verifyJob: Job? = null

    /** Wallet and account whose key is being verified or shown. */
    private var _shownFor: Pair<io.gaelium.wallet.wallet.Wallet, Int>? = null

    private fun WalletState.isOtherSessionThan(session: Pair<io.gaelium.wallet.wallet.Wallet, Int>?): Boolean {
        val unlocked = this as? WalletState.Unlocked ?: return true
        if (session == null) return false
        if (targetAccount != null) return unlocked.wallet !== session.first
        return unlocked.wallet !== session.first || unlocked.activeAccount != session.second
    }

    /** The name of the account whose key this is, from two accounts on; null otherwise. */
    private val _accountLabel = MutableStateFlow<String?>(null)
    val accountLabel: StateFlow<String?> = _accountLabel.asStateFlow()

    init {
        observeLock()
        viewModelScope.launch {
            walletStateHolder.state.collect { walletState ->
                _accountLabel.value = (walletState as? WalletState.Unlocked)?.let {
                    io.gaelium.wallet.ui.accounts.accountLabelFor(it.wallet, targetAccount ?: it.activeAccount)
                }
            }
        }
    }

    fun verifyAndReveal(password: CharArray) {
        val startState = walletStateHolder.state.value
        if (startState !is WalletState.Unlocked) {
            password.fill('\u0000')
            _uiState.value = ShowPrivateKeyUiState.AuthError("Wallet must be unlocked")
            return
        }
        val wallet = startState.wallet
        val account = targetAccount ?: startState.activeAccount
        if (account !in 0 until wallet.accountCount) {
            password.fill('\u0000')
            _uiState.value = ShowPrivateKeyUiState.AuthError("Verification failed")
            return
        }
        _uiState.value = ShowPrivateKeyUiState.Verifying

        verifyJob?.cancel()
        _shownFor = wallet to account
        verifyJob = viewModelScope.launch {
            try {
                val ok = walletStateHolder.verifyPassword(password)
                // The wallet may have been locked (or replaced) while the
                // password was being checked: never reveal a key then.
                if (!stillShowing(wallet, account)) return@launch
                if (ok) {
                    // The key of the ACTIVE account.
                    val wif = wallet.keyAt(account).privateKeyWif
                    val qr = qrEncoder.encode(wif)
                    if (!stillShowing(wallet, account)) return@launch
                    _uiState.value = ShowPrivateKeyUiState.Revealed(wif, qr)
                } else {
                    _uiState.value = ShowPrivateKeyUiState.AuthError("Wrong password")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                if (!stillShowing(wallet, account)) return@launch
                _uiState.value = ShowPrivateKeyUiState.AuthError(e.message ?: "Wallet not unlocked")
            } catch (_: Exception) {
                if (!stillShowing(wallet, account)) return@launch
                _uiState.value = ShowPrivateKeyUiState.AuthError("Verification failed")
            }
        }
    }

    /** The guard of every write: the same wallet, and the active account unless one was named. */
    private fun stillShowing(wallet: io.gaelium.wallet.wallet.Wallet, account: Int): Boolean =
        if (targetAccount != null) walletStateHolder.isUnlockedWallet(wallet)
        else walletStateHolder.isUnlockedWith(wallet, account)

    /**
     * On lock: cancel a verification in flight and hide a revealed key
     * (back to [ShowPrivateKeyUiState.AuthRequired]).
     */
    private fun observeLock() {
        viewModelScope.launch {
            walletStateHolder.state.collect { walletState ->
                // A lock, or another active account: cancel and hide.
                if (walletState is WalletState.Locked || walletState.isOtherSessionThan(_shownFor)) {
                    _shownFor = null
                    verifyJob?.cancel()
                    verifyJob = null
                    _uiState.value = ShowPrivateKeyUiState.AuthRequired
                }
            }
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = factory(targetAccount = null)

        /** [targetAccount] null: the active account; otherwise that account. */
        fun factory(targetAccount: Int?): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                ShowPrivateKeyViewModel(
                    walletStateHolder = app.walletStateHolder,
                    qrEncoder = QrBitmapEncoder { content ->
                        io.gaelium.wallet.ui.util.QrGenerator.encodeToBitmap(content)
                    },
                    targetAccount = targetAccount,
                )
            }
        }
    }
}
