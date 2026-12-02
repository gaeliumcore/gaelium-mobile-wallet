package io.gaelium.wallet.ui.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.ui.common.CoinSummarySource
import io.gaelium.wallet.ui.common.zeroAll
import io.gaelium.wallet.wallet.Wallet
import io.gaelium.wallet.wallet.WalletException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One line of the accounts list. */
data class AccountItem(
    val index: Int,
    val name: String,
    val address: String,
    val isActive: Boolean,
) {
    /** First 6 and last 6 characters of the address. */
    val shortAddress: String get() = shortAddress(address)
}

/** First 6 and last 6 characters of [address], joined by an ellipsis. */
fun shortAddress(address: String): String =
    if (address.length <= 12) address else address.take(6) + "…" + address.takeLast(6)

/** Balance of one account, loaded on demand. */
sealed interface AccountBalance {
    data object Loading : AccountBalance
    /** Everything the account holds (available + pending + maturing), as on Home. */
    data class Loaded(val totalSats: Long) : AccountBalance
    data object Failed : AccountBalance
}

/**
 * Deleting an account: first a warning
 * that says the account and its key will be DELETED from this phone and
 * shows the account's balance, then the wallet password.
 */
sealed interface DeleteFlow {
    data object None : DeleteFlow

    data class Warning(val index: Int, val name: String, val address: String, val balance: AccountBalance) : DeleteFlow {
        /** The balance is not known yet: the warning cannot be passed. */
        val balanceKnown: Boolean get() = balance !is AccountBalance.Loading

        /**
         * Non-zero balance, or a balance that could not be loaded: the
         * warning is reinforced and offers "Show private key" first.
         */
        val reinforced: Boolean get() = when (balance) {
            is AccountBalance.Loaded -> balance.totalSats != 0L
            AccountBalance.Failed -> true
            AccountBalance.Loading -> false
        }
    }

    data class Password(val index: Int, val name: String, val address: String, val error: String? = null) : DeleteFlow
    data class Working(val index: Int, val name: String) : DeleteFlow
}

/** The lines of the delete warning, in order (all shown BEFORE the password). */
fun deleteWarningLines(w: DeleteFlow.Warning): List<String> = buildList {
    add("The account ${w.name} and its private key will be deleted from this phone.")
    add("Without a copy of the key, the funds of this account will be lost.")
    add(
        when (val b = w.balance) {
            AccountBalance.Loading -> "Loading balance"
            is AccountBalance.Loaded ->
                "This account holds ${io.gaelium.wallet.util.GaelFormatter.formatGaelFull(b.totalSats)} GAEL."
            AccountBalance.Failed -> "The balance of this account could not be loaded."
        },
    )
    if (w.reinforced) {
        add(
            if (w.balance is AccountBalance.Loaded) {
                "This account still holds funds. Show its private key and keep a copy before you delete it."
            } else {
                "It may still hold funds. Show its private key and keep a copy before you delete it."
            },
        )
    }
}

/** Renaming an account: a name and the wallet password. */
sealed interface RenameFlow {
    data object None : RenameFlow
    data class Editing(val index: Int, val currentName: String, val error: String? = null) : RenameFlow
    data class Working(val index: Int) : RenameFlow
}

/**
 * The accounts of the open wallet: the Home selector and
 * Settings > Accounts. The selector exists only from two accounts on
 * ([showSelector]); with a single account nothing here is displayed.
 *
 * Balances are loaded when asked ([loadBalances], at the opening of the
 * list), with the same calculation as Home and Send. A result that arrives
 * after the wallet was locked or changed (an account added, renamed or
 * deleted gives a new wallet instance) is discarded.
 */
class AccountsViewModel(
    private val walletStateHolder: WalletStateHolder,
    private val summarySource: CoinSummarySource,
) : ViewModel() {

    private val _accounts = MutableStateFlow<List<AccountItem>>(emptyList())
    val accounts: StateFlow<List<AccountItem>> = _accounts.asStateFlow()

    /** Balances by ADDRESS (an index shifts when an account is deleted). */
    private val _balances = MutableStateFlow<Map<String, AccountBalance>>(emptyMap())
    val balances: StateFlow<Map<String, AccountBalance>> = _balances.asStateFlow()

    /** True from two accounts on: the selector appears on Home. */
    private val _showSelector = MutableStateFlow(false)
    val showSelector: StateFlow<Boolean> = _showSelector.asStateFlow()

    /** The wallet the list was built from (guard for late balances). */
    private var listedWallet: Wallet? = null
    private var balanceJob: Job? = null

    private val _rename = MutableStateFlow<RenameFlow>(RenameFlow.None)
    val rename: StateFlow<RenameFlow> = _rename.asStateFlow()

    private val _delete = MutableStateFlow<DeleteFlow>(DeleteFlow.None)
    val delete: StateFlow<DeleteFlow> = _delete.asStateFlow()
    private var deleteBalanceJob: Job? = null

    /** True below the limit of accounts: "Add account" can be used. */
    val canAddAccount: Boolean get() = _accounts.value.size < Wallet.MAX_KEYS

    init {
        viewModelScope.launch {
            walletStateHolder.state.collect { onWalletState(it) }
        }
    }

    private fun onWalletState(state: WalletState) {
        val unlocked = state as? WalletState.Unlocked
        val wallet = unlocked?.wallet
        if (wallet !== listedWallet) {
            balanceJob?.cancel()
            balanceJob = null
            _balances.value = emptyMap()
            // A flow started on another wallet (or before a lock) is void.
            _rename.value = RenameFlow.None
            deleteBalanceJob?.cancel()
            deleteBalanceJob = null
            _delete.value = DeleteFlow.None
        }
        listedWallet = wallet
        _accounts.value = if (unlocked == null) emptyList() else (0 until unlocked.wallet.accountCount).map { i ->
            AccountItem(
                index = i,
                name = unlocked.wallet.accountName(i),
                address = unlocked.wallet.addressOf(i),
                isActive = i == unlocked.activeAccount,
            )
        }
        _showSelector.value = _accounts.value.size >= 2
    }

    /** Loads the balance of every account (opening of the list). */
    fun loadBalances() {
        val wallet = listedWallet ?: return
        val addresses = _accounts.value.map { it.address }
        balanceJob?.cancel()
        _balances.value = addresses.associateWith { AccountBalance.Loading }
        balanceJob = viewModelScope.launch {
            for (address in addresses) {
                val balance = fetchBalance(address)
                if (!walletStateHolder.isUnlockedWallet(wallet)) return@launch
                _balances.value = _balances.value + (address to balance)
            }
        }
    }

    /** Loads the balance of one account (the delete warning). */
    internal suspend fun fetchBalance(address: String): AccountBalance = try {
        AccountBalance.Loaded(summarySource.summaryFor(address).totalSats)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        AccountBalance.Failed
    }

    /** Makes account [index] the active one; Home and every screen follow. */
    fun select(index: Int) {
        if (index !in _accounts.value.indices) return
        walletStateHolder.selectAccount(index)
    }

    // ---- Rename (Settings > Accounts) ----

    fun startRename(index: Int) {
        val account = _accounts.value.getOrNull(index) ?: return
        _rename.value = RenameFlow.Editing(index, account.name)
    }

    fun cancelRename() {
        if (_rename.value !is RenameFlow.Working) _rename.value = RenameFlow.None
    }

    /** Renames with the wallet password; a wrong password changes nothing. */
    fun confirmRename(newName: String, password: CharArray) {
        val editing = _rename.value as? RenameFlow.Editing
        val wallet = listedWallet
        if (editing == null || wallet == null) {
            zeroAll(password)
            return
        }
        val trimmed = newName.trim()
        val error = when {
            trimmed.isEmpty() -> EMPTY_NAME_MESSAGE
            trimmed.length > Wallet.MAX_NAME_LENGTH -> AddAccountViewModel.NAME_TOO_LONG_MESSAGE
            password.isEmpty() -> AddAccountViewModel.EMPTY_PASSWORD_MESSAGE
            else -> null
        }
        if (error != null) {
            zeroAll(password)
            _rename.value = editing.copy(error = error)
            return
        }
        _rename.value = RenameFlow.Working(editing.index)
        viewModelScope.launch {
            try {
                walletStateHolder.renameAccount(editing.index, trimmed, password)
                _rename.value = RenameFlow.None
            } catch (e: CancellationException) {
                throw e
            } catch (_: WalletException.DecryptionFailed) {
                if (walletStateHolder.isUnlockedWallet(wallet)) {
                    _rename.value = editing.copy(error = AddAccountViewModel.WRONG_PASSWORD_MESSAGE)
                }
            } catch (_: Exception) {
                if (walletStateHolder.isUnlockedWallet(wallet)) {
                    _rename.value = editing.copy(error = RENAME_FAILED_MESSAGE)
                }
            } finally {
                zeroAll(password)
            }
        }
    }

    // ---- Delete (Settings > Accounts) ----

    /**
     * Opens the warning for account [index] and loads its balance. Refused
     * for the last account (the option does not appear either).
     */
    fun requestDelete(index: Int) {
        val wallet = listedWallet ?: return
        val accounts = _accounts.value
        if (accounts.size < 2) return
        val account = accounts.getOrNull(index) ?: return
        _delete.value = DeleteFlow.Warning(index, account.name, account.address, AccountBalance.Loading)
        deleteBalanceJob?.cancel()
        deleteBalanceJob = viewModelScope.launch {
            val balance = fetchBalance(account.address)
            if (!walletStateHolder.isUnlockedWallet(wallet)) return@launch
            val current = _delete.value as? DeleteFlow.Warning ?: return@launch
            if (current.address != account.address) return@launch
            _delete.value = current.copy(balance = balance)
        }
    }

    /** From the warning to the password, once the balance is known. */
    fun continueToPassword() {
        val warning = _delete.value as? DeleteFlow.Warning ?: return
        if (!warning.balanceKnown) return
        _delete.value = DeleteFlow.Password(warning.index, warning.name, warning.address)
    }

    fun cancelDelete() {
        if (_delete.value is DeleteFlow.Working) return
        deleteBalanceJob?.cancel()
        _delete.value = DeleteFlow.None
    }

    /** Deletes with the wallet password; only from the password step. */
    fun confirmDelete(password: CharArray) {
        val step = _delete.value as? DeleteFlow.Password
        val wallet = listedWallet
        if (step == null || wallet == null) {
            zeroAll(password)
            return
        }
        if (password.isEmpty()) {
            _delete.value = step.copy(error = AddAccountViewModel.EMPTY_PASSWORD_MESSAGE)
            return
        }
        _delete.value = DeleteFlow.Working(step.index, step.name)
        viewModelScope.launch {
            try {
                walletStateHolder.deleteAccount(step.index, password)
                _delete.value = DeleteFlow.None
            } catch (e: CancellationException) {
                throw e
            } catch (_: WalletException.DecryptionFailed) {
                if (walletStateHolder.isUnlockedWallet(wallet)) {
                    _delete.value = step.copy(error = AddAccountViewModel.WRONG_PASSWORD_MESSAGE)
                }
            } catch (e: WalletException.LastAccount) {
                if (walletStateHolder.isUnlockedWallet(wallet)) {
                    _delete.value = step.copy(error = e.message ?: DELETE_FAILED_MESSAGE)
                }
            } catch (_: Exception) {
                if (walletStateHolder.isUnlockedWallet(wallet)) {
                    _delete.value = step.copy(error = DELETE_FAILED_MESSAGE)
                }
            } finally {
                zeroAll(password)
            }
        }
    }

    companion object {
        internal const val DELETE_FAILED_MESSAGE = "The account could not be deleted. Nothing was changed."
        internal const val EMPTY_NAME_MESSAGE = "Account name cannot be empty"
        internal const val RENAME_FAILED_MESSAGE = "The account could not be renamed. Nothing was changed."

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                AccountsViewModel(
                    walletStateHolder = app.walletStateHolder,
                    summarySource = CoinSummarySource.fromElectrum(app.electrumClient, app.coinbaseMemory),
                )
            }
        }
    }
}
