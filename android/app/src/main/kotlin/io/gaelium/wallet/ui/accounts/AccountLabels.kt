package io.gaelium.wallet.ui.accounts

import io.gaelium.wallet.tx.SendPlan
import io.gaelium.wallet.wallet.Wallet

/**
 * The name of account [index] to show on a screen, so that one knows which
 * account it is about. Null with a single account: the screen
 * then stays exactly as it was.
 */
fun accountLabelFor(wallet: Wallet, index: Int): String? =
    if (wallet.accountCount >= 2 && index in 0 until wallet.accountCount) wallet.accountName(index) else null

/** The "From" line of the send confirmation: the account spent from, from two accounts on. */
fun fromAccountName(plan: SendPlan): String? = accountLabelFor(plan.wallet, plan.account)
