package io.gaelium.wallet.ui.receive

import android.graphics.Bitmap

/**
 * State of the Receive screen.
 */
sealed interface ReceiveUiState {
    /** Wallet is not unlocked. */
    data object WalletLocked : ReceiveUiState

    /** Waiting for wallet state resolution. */
    data object Loading : ReceiveUiState

    /** Address and QR ready to display. */
    data class Ready(
        val address: String,
        val qrBitmap: Bitmap,
    ) : ReceiveUiState
}
