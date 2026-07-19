package io.gaelium.wallet.ui.showkey

import android.graphics.Bitmap

sealed interface ShowPrivateKeyUiState {
    data object AuthRequired : ShowPrivateKeyUiState
    data object Verifying : ShowPrivateKeyUiState
    data class AuthError(val message: String) : ShowPrivateKeyUiState
    data class Revealed(val wif: String, val qrBitmap: Bitmap?) : ShowPrivateKeyUiState
}
