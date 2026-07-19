package io.gaelium.wallet.ui.txdetail

import io.gaelium.wallet.tx.TxDetail

sealed interface TxDetailUiState {
    data object Loading : TxDetailUiState
    data class Loaded(val detail: TxDetail) : TxDetailUiState
    data class Error(val message: String) : TxDetailUiState
}
