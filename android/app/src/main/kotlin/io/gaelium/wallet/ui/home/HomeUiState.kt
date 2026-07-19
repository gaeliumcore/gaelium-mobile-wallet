package io.gaelium.wallet.ui.home

/**
 * State of the Home screen, exposed as a StateFlow by HomeViewModel.
 */
sealed interface HomeUiState {
    /** Wallet is not unlocked. */
    data object WalletLocked : HomeUiState

    /** Initial state or explicit reload in progress. */
    data object Loading : HomeUiState

    /** Balance successfully fetched. */
    data class Success(
        val address: String,
        val confirmedSats: Long,
        val unconfirmedSats: Long,
    ) : HomeUiState

    /** Fetch failed. Human-readable message ready to display. */
    data class Error(val message: String) : HomeUiState
}
