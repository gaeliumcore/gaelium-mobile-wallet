package io.gaelium.wallet.legacy.v100.state

import io.gaelium.wallet.legacy.v100.wallet.Wallet

/**
 * Observable state of the active wallet.
 *
 * [Locked] — no wallet is loaded into memory. The UI should show an
 * onboarding or unlock screen.
 *
 * [Unlocked] — a wallet is loaded and ready for use. The UI can query
 * balances, build transactions, etc.
 */
sealed interface WalletState {

    data object Locked : WalletState

    data class Unlocked(
        /** The in-memory wallet instance. */
        val wallet: Wallet,
        /** Logical name used to identify the wallet (e.g. "default", "legacy-dev"). */
        val logicalName: String,
    ) : WalletState
}
