package io.gaelium.wallet.state

import io.gaelium.wallet.wallet.Wallet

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
        /**
         * Index of the ACTIVE account: balance, history, Receive, Send
         * and the key shown all follow it. Always a valid index of [wallet].
         */
        val activeAccount: Int = 0,
    ) : WalletState {
        /** Address of the active account. */
        val activeAddress: String get() = wallet.addressOf(activeAccount)
    }
}
