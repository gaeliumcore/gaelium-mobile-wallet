package io.gaelium.wallet.ui.settings

sealed interface SettingsUiState {
    data object Idle : SettingsUiState
    data object Exporting : SettingsUiState
    data class ExportSuccess(val filename: String) : SettingsUiState
    data class ExportError(val message: String) : SettingsUiState
    /** The file read back differs from what was written. */
    data object ExportNotVerified : SettingsUiState
}

/** Export: the password first, then the file picker. */
sealed interface ExportFlow {
    data object None : ExportFlow
    data class AskPassword(val error: String? = null) : ExportFlow
    data object Checking : ExportFlow
    /** Password checked: the screen opens the file picker with [filename]. */
    data class PickFile(val filename: String) : ExportFlow
}
