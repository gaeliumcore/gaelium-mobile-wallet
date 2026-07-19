package io.gaelium.wallet.ui.create

sealed interface CreateWalletUiState {
    data object Idle : CreateWalletUiState
    data object Loading : CreateWalletUiState
    data class Error(val message: String) : CreateWalletUiState
    /** One-shot: the UI observes this via LaunchedEffect and navigates to Home. */
    data object Success : CreateWalletUiState
}
