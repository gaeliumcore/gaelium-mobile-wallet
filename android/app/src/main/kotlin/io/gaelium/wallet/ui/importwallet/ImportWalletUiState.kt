package io.gaelium.wallet.ui.importwallet

sealed interface ImportWalletUiState {
    data object Idle : ImportWalletUiState
    data object Loading : ImportWalletUiState
    data class Error(val message: String) : ImportWalletUiState
    /** One-shot: the UI observes this via LaunchedEffect and navigates to Home. */
    data object Success : ImportWalletUiState
}
