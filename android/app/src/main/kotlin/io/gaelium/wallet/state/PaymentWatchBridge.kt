package io.gaelium.wallet.state

import io.gaelium.wallet.notify.AccountRef
import io.gaelium.wallet.notify.PaymentWatchStore
import io.gaelium.wallet.wallet.Wallet
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The only link between the unlocked wallet and the payment watch,
 * in that direction only: the PUBLIC address and the name of each account
 * are handed to [PaymentWatchStore], nothing else. While the option is on,
 * every unlocked state (unlock, add, rename, delete) brings the list in
 * line with the accounts, so the list erased by a wallet replacement is
 * rebuilt at the next unlock.
 */
class PaymentWatchBridge(
    private val holder: WalletStateHolder,
    private val store: PaymentWatchStore,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    fun start(scope: CoroutineScope): Job = scope.launch {
        holder.state.collect { state ->
            if (state is WalletState.Unlocked) {
                val accounts = accountsOf(state.wallet)
                withContext(ioDispatcher) { store.syncAccounts(accounts) }
            }
        }
    }

    companion object {
        /** Public address and name of every account; read at once, on the caller's thread. */
        fun accountsOf(wallet: Wallet): List<AccountRef> =
            (0 until wallet.accountCount).map { AccountRef(wallet.addressOf(it), wallet.accountName(it)) }
    }
}
