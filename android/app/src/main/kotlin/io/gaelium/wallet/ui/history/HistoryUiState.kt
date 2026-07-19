package io.gaelium.wallet.ui.history

import io.gaelium.wallet.tx.TxSummary

sealed interface HistoryUiState {
    data object Loading : HistoryUiState

    data class Loaded(
        val transactions: List<TxSummary>,
        val isLoadingMore: Boolean,
        val hasMore: Boolean,
    ) : HistoryUiState

    data class Error(val message: String) : HistoryUiState
}
