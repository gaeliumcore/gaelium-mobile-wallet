package io.gaelium.wallet.ui.scanqr

sealed interface ScanQrUiState {
    data object Idle : ScanQrUiState
    data object PermissionRequired : ScanQrUiState
    data object PermissionPermanentlyDenied : ScanQrUiState
    data object Scanning : ScanQrUiState
    data class Scanned(val payload: String) : ScanQrUiState
    data class Error(val message: String) : ScanQrUiState
}
