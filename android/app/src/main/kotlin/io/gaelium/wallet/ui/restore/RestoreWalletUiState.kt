package io.gaelium.wallet.ui.restore

sealed interface RestoreWalletUiState {
    data object AwaitingFile : RestoreWalletUiState
    data class FileLoaded(val walletName: String, val exportedAt: String) : RestoreWalletUiState
    data object Restoring : RestoreWalletUiState
    data class Error(val message: String) : RestoreWalletUiState
    data object Success : RestoreWalletUiState
}
