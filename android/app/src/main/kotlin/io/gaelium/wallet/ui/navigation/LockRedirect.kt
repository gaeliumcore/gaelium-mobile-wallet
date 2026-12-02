package io.gaelium.wallet.ui.navigation

import io.gaelium.wallet.state.WalletState

/**
 * Screens that show or act on an OPEN wallet. When the wallet gets locked
 * (automatic lock after inactivity, Settings > Lock wallet, restore of the
 * previous wallet), none of them may stay on screen.
 */
internal val UNLOCKED_ONLY_ROUTES: Set<String> = setOf(
    Destinations.HOME,
    Destinations.RECEIVE,
    Destinations.SEND,
    Destinations.SETTINGS,
    Destinations.SHOW_KEY,
    Destinations.SCAN_QR,
    Destinations.HISTORY,
    Destinations.TX_DETAIL,
    Destinations.ACCOUNTS,
    Destinations.ADD_ACCOUNT,
    Destinations.SHOW_ACCOUNT_KEY,
)

/**
 * Pure navigation decision, unit-tested: where to go when the wallet
 * [state] changes while [currentRoute] is displayed. Returns the unlock
 * route if a locked wallet would otherwise stay behind an open-wallet
 * screen, null if nothing must change.
 */
internal fun lockRedirectTarget(currentRoute: String?, state: WalletState): String? =
    if (state is WalletState.Locked && currentRoute in UNLOCKED_ONLY_ROUTES) Destinations.UNLOCK else null
