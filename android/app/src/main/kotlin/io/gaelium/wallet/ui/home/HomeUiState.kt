package io.gaelium.wallet.ui.home

/**
 * State of the Home screen, exposed as a StateFlow by HomeViewModel.
 */
sealed interface HomeUiState {
    /** Wallet is not unlocked. */
    data object WalletLocked : HomeUiState

    /** Initial state or explicit reload in progress. */
    data object Loading : HomeUiState

    /**
     * Balance successfully fetched, with the Send screen's categories
     * (same [io.gaelium.wallet.tx.CoinScanner] calculation).
     */
    data class Success(
        val address: String,
        /** Everything the wallet holds: available + pending + maturing. */
        val totalSats: Long,
        val pendingSats: Long,
        val maturingSats: Long,
    ) : HomeUiState {
        /** Small line under the total, or null when everything is available. */
        val detailLine: String? get() = pendingMaturingLine(pendingSats, maturingSats)
    }

    /** Fetch failed. Human-readable message ready to display. */
    data class Error(val message: String) : HomeUiState
}

/**
 * "12.5 GAEL pending · 50 GAEL maturing", with the same words and the same
 * formatter as the Send screen; one part only if the other is zero; null if
 * both are zero.
 */
internal fun pendingMaturingLine(
    pendingSats: Long,
    maturingSats: Long,
    format: (Long) -> String = io.gaelium.wallet.util.GaelFormatter::formatGaelAdaptive,
): String? {
    val parts = buildList {
        if (pendingSats != 0L) add("${format(pendingSats)} GAEL pending")
        if (maturingSats != 0L) add("${format(maturingSats)} GAEL maturing")
    }
    return if (parts.isEmpty()) null else parts.joinToString(" \u00B7 ")
}
