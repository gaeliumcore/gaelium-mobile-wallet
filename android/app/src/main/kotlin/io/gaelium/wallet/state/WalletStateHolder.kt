package io.gaelium.wallet.state

import androidx.annotation.VisibleForTesting
import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.wallet.Wallet
import io.gaelium.wallet.wallet.WalletException
import io.gaelium.wallet.wallet.WalletRepository
import io.gaelium.wallet.wallet.WalletSnapshot
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Application-scoped holder for the wallet lifecycle.
 *
 * Exposes a [StateFlow] of [WalletState] that ViewModels observe to
 * decide what to display (onboarding vs main UI). All mutations go
 * through this single chokepoint.
 *
 * Thread safety: mutations are not synchronized because they only run
 * from the main thread (ViewModel scope). If that changes, add a Mutex.
 *
 * @param baseDir the app-private files directory (context.filesDir on
 *                Android, a TemporaryFolder in JVM tests).
 */
class WalletStateHolder(
    baseDir: File,
    private val cpuDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Where the active account INDEX is remembered between launches. */
    private val activeAccountStore: ActiveAccountStore = ActiveAccountStore.InMemory(),
    /**
     * Called after every write that puts ANOTHER wallet in place (create or
     * import, replacement after confirmation, restore from backup, restore previous wallet).
     * Biometric unlock is turned off there: the password may differ.
     */
    private val onStoredWalletReplaced: () -> Unit = {},
) {

    /**
     * A confirmed permission to replace the wallet stored right now. Issued
     * only by [authorizeReplacementWithPassword] or
     * [authorizeReplacementWithConfirmationWord]; single use, bound to the
     * fingerprint of the current wallet file, valid [REPLACEMENT_VALIDITY_MS].
     */
    private class ReplacementAuthorization(val fileFingerprint: ByteArray, val issuedAt: Long)

    @Volatile
    private var replacementAuthorization: ReplacementAuthorization? = null

    private val repository = WalletRepository(baseDir)
    private val _state = MutableStateFlow<WalletState>(WalletState.Locked)

    /**
     * Every state change goes through here. A wallet that stops being the
     * unlocked one (lock, swap, replacement) is wiped: its keys are
     * released, so no screen that kept a reference can sign with it.
     * The holder itself keeps no other reference to any wallet.
     */
    private fun setState(newState: WalletState) {
        val previous = (_state.value as? WalletState.Unlocked)?.wallet
        _state.value = newState
        if (previous != null && previous !== (newState as? WalletState.Unlocked)?.wallet) {
            previous.wipe()
        }
    }

    /** Read-only observable wallet state. Initial value is [WalletState.Locked]. */
    val state: StateFlow<WalletState> = _state.asStateFlow()

    /** True if a persisted wallet file exists on disk. */
    fun hasPersisted(): Boolean = repository.exists()

    /**
     * Confirmation path (a): the user proves they know the CURRENT wallet's
     * password. The file is decrypted to check it; the wallet state is not
     * changed. On success the next create / import / restore may replace
     * the current wallet (once).
     *
     * @throws WalletException.NotFound if there is no wallet to replace
     * @throws WalletException.DecryptionFailed if the password is wrong
     * @throws WalletException.Corrupted if the file cannot be checked
     */
    suspend fun authorizeReplacementWithPassword(password: CharArray) {
        try {
            withContext(cpuDispatcher) {
                val fingerprint = repository.currentFileFingerprint() ?: throw WalletException.NotFound()
                repository.load(password)
                replacementAuthorization = ReplacementAuthorization(fingerprint, clock())
            }
        } finally {
            password.fill('\u0000')
        }
    }

    /**
     * Confirmation path (b), "I forgot my password": the user must type
     * exactly [REPLACEMENT_CONFIRMATION_WORD] (case sensitive, no spaces).
     *
     * @return true if accepted (the next create / import / restore may
     *         replace the current wallet, once), false otherwise
     */
    fun authorizeReplacementWithConfirmationWord(typed: String): Boolean {
        if (typed != REPLACEMENT_CONFIRMATION_WORD) return false
        val fingerprint = repository.currentFileFingerprint() ?: return false
        replacementAuthorization = ReplacementAuthorization(fingerprint, clock())
        return true
    }

    /** Drops any pending replacement authorization (user left the flow). */
    fun clearReplacementAuthorization() {
        replacementAuthorization = null
    }

    /**
     * Decides whether the write about to happen may replace a stored
     * wallet. No stored wallet: false (plain save). Stored wallet: consumes
     * a valid authorization and returns true, or throws AlreadyExists.
     */
    private fun takeReplacementPermission(): Boolean {
        val current = repository.currentFileFingerprint() ?: return false
        val auth = replacementAuthorization
        replacementAuthorization = null
        val valid = auth != null &&
            auth.fileFingerprint.contentEquals(current) &&
            clock() - auth.issuedAt in 0..REPLACEMENT_VALIDITY_MS
        if (!valid) {
            throw WalletException.AlreadyExists("Replacing the current wallet was not confirmed")
        }
        return true
    }

    /**
     * Unlock an existing persisted wallet with the given [password].
     *
     * On success the state transitions to [WalletState.Unlocked].
     * On failure (wrong password, missing file, etc.) the state stays
     * [WalletState.Locked] and the exception is thrown to the caller.
     *
     * @throws WalletException.NotFound if no wallet file exists
     * @throws WalletException.DecryptionFailed if the password is wrong
     * @throws WalletException.UnsupportedVersion if schema is incompatible
     */
    suspend fun unlock(password: CharArray) {
        try {
            val wallet = withContext(cpuDispatcher) {
                repository.load(password)
            }
            setState(WalletState.Unlocked(
                wallet = wallet,
                logicalName = wallet.name,
                activeAccount = restoredActiveAccount(wallet),
            ))
        } finally {
            password.fill('\u0000')
        }
    }

    /**
     * Create a new wallet, persist it encrypted with [password], and
     * transition to [WalletState.Unlocked].
     *
     * A stored wallet is replaced only after a confirmed authorization
     * (see [authorizeReplacementWithPassword]); the replaced one is kept as
     * the previous wallet.
     *
     * @param name human-readable wallet name (must not be blank)
     * @throws IllegalArgumentException if [name] is blank
     * @throws WalletException.AlreadyExists if a wallet is stored and its
     *         replacement was not confirmed (nothing written)
     * @throws WalletException.IoError if writing to disk fails
     */
    suspend fun createNew(name: String, password: CharArray) {
        require(name.isNotBlank()) { "Wallet name must not be blank" }
        try {
            val wallet = withContext(cpuDispatcher) {
                val w = Wallet.createNew(name)
                persistNew(w, password)
                w
            }
            setState(WalletState.Unlocked(
                wallet = wallet,
                logicalName = name,
                activeAccount = startOnFirstAccount(),
            ))
        } finally {
            password.fill('\u0000')
        }
    }

    /**
     * Import a wallet from a WIF-encoded private key, persist it
     * encrypted with [password], and transition to [WalletState.Unlocked].
     *
     * @param wif the WIF-encoded private key (secret, will be zeroed)
     * @param name human-readable wallet name (must not be blank)
     * @param password encryption password (secret, will be zeroed)
     * A stored wallet is replaced only after a confirmed authorization.
     *
     * @throws IllegalArgumentException if [name] is blank or [wif] is invalid
     * @throws WalletException.AlreadyExists if a wallet is stored and its
     *         replacement was not confirmed (nothing written)
     * @throws WalletException.IoError if writing to disk fails
     */
    suspend fun importFromWif(
        wif: CharArray,
        name: String,
        password: CharArray,
    ) {
        require(name.isNotBlank()) { "Wallet name must not be blank" }
        try {
            val wallet = withContext(cpuDispatcher) {
                val params = GaeliumMainNetParams.instance
                val key = GaeliumKeyGenerator.fromWif(wif, params)
                val w = Wallet.fromSnapshot(
                    WalletSnapshot(
                        version = Wallet.SCHEMA_VERSION,
                        name = name,
                        createdAt = System.currentTimeMillis(),
                        wifs = listOf(key.privateKeyWif),
                        defaultReceiveIndex = 0,
                        defaultChangeIndex = 0,
                    ),
                    params,
                )
                persistNew(w, password)
                w
            }
            setState(WalletState.Unlocked(
                wallet = wallet,
                logicalName = name,
                activeAccount = startOnFirstAccount(),
            ))
        } finally {
            wif.fill('\u0000')
            password.fill('\u0000')
        }
    }

    /**
     * Verify [password] against the persisted wallet without altering
     * the global state. Used for re-authentication (e.g. before showing
     * the private key).
     *
     * @return true if decryption succeeds, false otherwise
     */
    suspend fun verifyPassword(password: CharArray): Boolean {
        return try {
            withContext(cpuDispatcher) {
                repository.load(password)
            }
            true
        } catch (_: WalletException.DecryptionFailed) {
            false
        } catch (_: Exception) {
            false
        } finally {
            password.fill('\u0000')
        }
    }

    /**
     * Restore a wallet from a [WalletBackupFile] encrypted with [password].
     *
     * The backup is fully decrypted, parsed and its keys validated in
     * memory FIRST. Only then is its encrypted content written. Any failure
     * (wrong password, corrupted or truncated backup, invalid keys) throws
     * before anything is written: the stored wallet is never modified.
     *
     * A stored wallet is replaced only after a confirmed authorization.
     *
     * @throws WalletException.DecryptionFailed if the password is wrong
     * @throws WalletException.Corrupted if the backup content is invalid
     * @throws WalletException.AlreadyExists if a wallet is stored and its
     *         replacement was not confirmed
     * @throws WalletException.IoError if writing fails
     */
    suspend fun restoreFromBackup(
        backup: io.gaelium.wallet.backup.WalletBackupFile,
        password: CharArray,
    ) {
        try {
            val wallet = withContext(cpuDispatcher) {
                val verified = repository.decodeVerified(backup.encryptedContent, password)
                repository.writeRawEncrypted(backup.encryptedContent, takeReplacementPermission())
                onStoredWalletReplaced()
                verified
            }
            setState(WalletState.Unlocked(
                wallet = wallet,
                logicalName = backup.walletName,
                activeAccount = startOnFirstAccount(),
            ))
        } finally {
            password.fill('\u0000')
        }
    }

    /**
     * Lock the wallet: revert to [WalletState.Locked] and wipe the wallet
     * that was unlocked (its keys are released, see [Wallet.wipe]). The
     * persisted file on disk is untouched.
     */
    fun lock() {
        setState(WalletState.Locked)
    }

    // ---- Accounts ----

    /**
     * Add an account with a freshly generated key. Returns its index.
     * Every account operation asks for the wallet password: the stored file
     * is decrypted with it (a wrong password writes nothing), changed,
     * re-encrypted and written atomically.
     *
     * @throws WalletException.DecryptionFailed if the password is wrong
     * @throws WalletException.AccountLimitReached at 20 accounts
     */
    suspend fun addAccount(password: CharArray, name: String? = null): Int =
        changeAccounts(password) { wallet -> wallet.generateAndAppendKey(name) }

    /**
     * Add an account from a WIF private key. Returns its index. The wallet
     * is not replaced.
     *
     * @throws IllegalArgumentException if the WIF is invalid
     * @throws WalletException.DuplicateAccount if the key is already an account
     * @throws WalletException.AccountLimitReached at 20 accounts
     * @throws WalletException.DecryptionFailed if the password is wrong
     */
    suspend fun addAccountFromWif(wif: CharArray, password: CharArray, name: String? = null): Int =
        try {
            changeAccounts(password) { wallet -> wallet.importWifAndAppendKey(wif, name) }
        } finally {
            wif.fill('\u0000')
        }

    /** Rename account [index]. @throws WalletException.DecryptionFailed if the password is wrong */
    suspend fun renameAccount(index: Int, newName: String, password: CharArray) {
        changeAccounts(password) { wallet -> wallet.renameAccount(index, newName) }
    }

    /**
     * Delete account [index].
     * @throws WalletException.LastAccount if it is the only account
     * @throws WalletException.DecryptionFailed if the password is wrong
     */
    suspend fun deleteAccount(index: Int, password: CharArray) {
        changeAccounts(password, activeAfter = { active ->
            when {
                index < active -> active - 1
                index == active -> 0
                else -> active
            }
        }) { wallet -> wallet.deleteAccount(index) }
    }

    /**
     * Read the stored wallet with [password] (this is the password check),
     * apply [change] to that copy, write it back atomically, and only then
     * make it the unlocked wallet. Any failure before the write leaves the
     * file byte for byte as it was.
     */
    private suspend fun <T> changeAccounts(
        password: CharArray,
        activeAfter: (Int) -> Int = { it },
        change: (Wallet) -> T,
    ): T {
        try {
            val active = (_state.value as? WalletState.Unlocked)?.activeAccount
                ?: throw IllegalStateException("Wallet must be unlocked")
            val (wallet, result) = withContext(cpuDispatcher) {
                val loaded = repository.load(password)
                val result = change(loaded)
                repository.update(loaded, password)
                loaded to result
            }
            onAccountsChanged(wallet, activeAfter(active).coerceIn(0, wallet.accountCount - 1))
            return result
        } finally {
            password.fill('\u0000')
        }
    }

    /** The changed wallet becomes the unlocked one; the old instance is wiped. */
    private fun onAccountsChanged(wallet: Wallet, active: Int) {
        activeAccountStore.save(active)
        setState(WalletState.Unlocked(wallet = wallet, logicalName = wallet.name, activeAccount = active))
    }

    /**
     * Make account [index] the active one. For the loads in flight it
     * is like a lock: the state changes, every screen cancels what it
     * was loading, and a late result for the former account is discarded by
     * [isUnlockedWith]. The wallet itself is not wiped (it stays unlocked).
     */
    fun selectAccount(index: Int) {
        val current = _state.value as? WalletState.Unlocked ?: throw IllegalStateException("Wallet must be unlocked")
        require(index in 0 until current.wallet.accountCount) { "No account $index" }
        if (index == current.activeAccount) return
        activeAccountStore.save(index)
        setState(current.copy(activeAccount = index))
    }

    /** The stored index if it is an account of [wallet], otherwise account 1. */
    private fun restoredActiveAccount(wallet: Wallet): Int {
        val stored = activeAccountStore.load()
        if (stored != null && stored in 0 until wallet.accountCount) return stored
        activeAccountStore.save(0)
        return 0
    }

    /** A wallet just created, imported or restored starts on account 1. */
    private fun startOnFirstAccount(): Int {
        activeAccountStore.save(0)
        return 0
    }

    /** True if a replaced wallet is kept and can be brought back. */
    fun hasPreviousWallet(): Boolean = repository.hasPreviousWallet()

    /**
     * Exchange the current wallet with the previous one (reversible). The
     * holder is locked afterwards: the wallet now stored needs its own
     * password.
     *
     * @throws WalletException.NoPreviousWallet if none is kept
     */
    suspend fun swapWithPreviousWallet() {
        withContext(cpuDispatcher) { repository.swapWithPrevious() }
        onStoredWalletReplaced()
        setState(WalletState.Locked)
    }

    private fun persistNew(wallet: Wallet, password: CharArray) {
        if (takeReplacementPermission()) repository.replace(wallet, password) else repository.save(wallet, password)
        onStoredWalletReplaced()
    }

    /**
     * True only if the wallet is currently unlocked, is the very same
     * [wallet] instance AND [account] is still the active account.
     * Asynchronous loaders capture the wallet and the account when they
     * start and call this after every suspension point, before writing any
     * UI state: a result that arrives after a lock, a wallet change or an
     * account change must be discarded.
     */
    fun isUnlockedWith(wallet: Wallet, account: Int): Boolean {
        val unlocked = _state.value as? WalletState.Unlocked ?: return false
        return unlocked.wallet === wallet && unlocked.activeAccount == account
    }

    /**
     * True only if [wallet] is still the unlocked wallet, WHATEVER the active
     * account. For the loads that concern every account, or one named
     * account (the accounts list, the key of the account about to be deleted):
     * a lock or any change of the accounts (a new wallet instance) voids them.
     */
    fun isUnlockedWallet(wallet: Wallet): Boolean =
        (_state.value as? WalletState.Unlocked)?.wallet === wallet

    /** True while a replacement authorization is pending. Tests only. */
    @VisibleForTesting(otherwise = VisibleForTesting.NONE)
    internal fun hasPendingReplacementAuthorization(): Boolean = replacementAuthorization != null

    /** Internal setter for test/debug bootstrap. Not for production use. */
    @VisibleForTesting(otherwise = VisibleForTesting.NONE)
    internal fun forceState(newState: WalletState) {
        _state.value = newState
    }

    companion object {
        const val LEGACY_DEV_NAME = "legacy-dev"

        /** Word to type, exactly, on the "I forgot my password" path. */
        const val REPLACEMENT_CONFIRMATION_WORD = "REPLACE"

        /** How long a replacement authorization stays valid. */
        const val REPLACEMENT_VALIDITY_MS = 10L * 60 * 1000
    }
}
