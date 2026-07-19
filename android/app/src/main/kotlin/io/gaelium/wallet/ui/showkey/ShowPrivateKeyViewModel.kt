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
) : ViewModel() {

    private val _uiState = MutableStateFlow<ShowPrivateKeyUiState>(ShowPrivateKeyUiState.AuthRequired)
    val uiState: StateFlow<ShowPrivateKeyUiState> = _uiState.asStateFlow()

    fun verifyAndReveal(password: CharArray) {
        _uiState.value = ShowPrivateKeyUiState.Verifying

        viewModelScope.launch {
            try {
                val ok = walletStateHolder.verifyPassword(password)
                if (ok) {
                    val state = walletStateHolder.state.value
                    check(state is WalletState.Unlocked) { "Wallet must be unlocked" }
                    val wallet = state.wallet
                    val wif = wallet.keyAt(wallet.defaultReceiveIndex).privateKeyWif
                    val qr = qrEncoder.encode(wif)
                    _uiState.value = ShowPrivateKeyUiState.Revealed(wif, qr)
                } else {
                    _uiState.value = ShowPrivateKeyUiState.AuthError("Wrong password")
                }
            } catch (e: IllegalStateException) {
                _uiState.value = ShowPrivateKeyUiState.AuthError(e.message ?: "Wallet not unlocked")
            } catch (_: Exception) {
                _uiState.value = ShowPrivateKeyUiState.AuthError("Verification failed")
            }
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                ShowPrivateKeyViewModel(
                    walletStateHolder = app.walletStateHolder,
                    qrEncoder = QrBitmapEncoder { content ->
                        io.gaelium.wallet.ui.util.QrGenerator.encodeToBitmap(content)
                    },
                )
            }
        }
    }
}
