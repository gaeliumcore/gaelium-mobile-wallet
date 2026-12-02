package io.gaelium.wallet.wallet

import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.ui.accounts.AddAccountMode
import io.gaelium.wallet.ui.accounts.AddAccountViewModel
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Adding or importing an account pre-fills the name
 * with the first free "Account N", never a name already in use.
 * Throwaway keys generated on the fly.
 */
class AccountNameSuggestionTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val params = GaeliumMainNetParams.instance

    private fun walletNamed(vararg names: String): Wallet {
        val wallet = Wallet.createNew(names.first(), params)
        names.drop(1).forEach { wallet.generateAndAppendKey(it) }
        return wallet
    }

    @Test
    fun `a single account wallet suggests Account 2`() {
        assertEquals("Account 2", walletNamed("Main").firstFreeAccountName())
    }

    @Test
    fun `the first free number is taken, a gap included`() {
        assertEquals("Account 4", walletNamed("Main", "Account 2", "Account 3").firstFreeAccountName())
        assertEquals("Account 2", walletNamed("Main", "Account 3").firstFreeAccountName())
    }

    @Test
    fun `a name typed differently still counts as taken`() {
        assertEquals("Account 3", walletNamed("Main", " account 2 ").firstFreeAccountName())
        assertEquals("Account 2", walletNamed("Account 1").firstFreeAccountName())
    }

    @Test
    fun `after a deletion the freed name is offered again, and no duplicate is made`() {
        val wallet = walletNamed("Main", "Account 2", "Account 3")
        wallet.deleteAccount(1)
        assertEquals("Account 2", wallet.firstFreeAccountName())
        // Formerly a blank name gave "Account <count>", here "Account 3": a duplicate.
        val index = wallet.generateAndAppendKey(null)
        assertEquals("Account 2", wallet.accountName(index))
        assertEquals(3, (0 until wallet.accountCount).map { wallet.accountName(it) }.toSet().size)
    }

    @Test
    fun `the add account screen pre-fills the name for both modes`() {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        holder.forceState(WalletState.Unlocked(wallet = walletNamed("Main", "Account 2"), logicalName = "Main"))
        assertEquals("Account 3", AddAccountViewModel(holder, AddAccountMode.CREATE).suggestedName)
        assertEquals("Account 3", AddAccountViewModel(holder, AddAccountMode.IMPORT).suggestedName)
    }

    @Test
    fun `locked, nothing is suggested`() {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        assertEquals("", AddAccountViewModel(holder, AddAccountMode.CREATE).suggestedName)
    }
}
