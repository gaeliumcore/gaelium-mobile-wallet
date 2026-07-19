package io.gaelium.wallet.ui.settings

sealed interface SettingsUiState {
    data object Idle : SettingsUiState
    data object Exporting : SettingsUiState
    data class ExportSuccess(val filename: String) : SettingsUiState
    data class ExportError(val message: String) : SettingsUiState
}
