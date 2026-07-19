package io.gaelium.wallet.ui.scanqr

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class ScanQrViewModel : ViewModel() {

    private val _state = MutableStateFlow<ScanQrUiState>(ScanQrUiState.Idle)
    val state: StateFlow<ScanQrUiState> = _state.asStateFlow()

    fun onPermissionResult(granted: Boolean, permanentlyDenied: Boolean) {
        _state.value = when {
            granted -> ScanQrUiState.Scanning
            permanentlyDenied -> ScanQrUiState.PermissionPermanentlyDenied
            else -> ScanQrUiState.PermissionRequired
        }
    }

    fun onScanSuccess(payload: String) {
        _state.value = ScanQrUiState.Scanned(payload)
    }

    fun onScanError(msg: String) {
        _state.value = ScanQrUiState.Error(msg)
    }

    fun reset() {
        _state.value = ScanQrUiState.Idle
    }
}
