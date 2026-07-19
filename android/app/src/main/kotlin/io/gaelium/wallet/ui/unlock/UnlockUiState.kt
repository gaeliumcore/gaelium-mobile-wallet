package io.gaelium.wallet.ui.unlock

sealed interface UnlockUiState {
    data object Idle : UnlockUiState
    data object Loading : UnlockUiState
    data class Error(val message: String) : UnlockUiState
    /** One-shot: the UI observes this via LaunchedEffect and navigates to Home. */
    data object Success : UnlockUiState
}
