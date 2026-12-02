package io.gaelium.wallet.legacy.v100.state

import androidx.annotation.VisibleForTesting
import io.gaelium.wallet.legacy.v100.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.legacy.v100.wallet.Wallet
import io.gaelium.wallet.legacy.v100.wallet.WalletException
import io.gaelium.wallet.legacy.v100.wallet.WalletRepository
import io.gaelium.wallet.legacy.v100.wallet.WalletSnapshot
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
) {

    private val repository = WalletRepository(baseDir)
    private val _state = MutableStateFlow<WalletState>(WalletState.Locked)

    /** Read-only observable wallet state. Initial value is [WalletState.Locked]. */
    val state: StateFlow<WalletState> = _state.asStateFlow()

    /** True if a persisted wallet file exists on disk. */
    fun hasPersisted(): Boolean = repository.exists()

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
            _state.value = WalletState.Unlocked(
                wallet = wallet,
                logicalName = wallet.name,
            )
        } finally {
            password.fill('\u0000')
        }
    }

    /**
     * Create a new wallet, persist it encrypted with [password], and
     * transition to [WalletState.Unlocked].
     *
     * @param name human-readable wallet name (must not be blank)
     * @throws IllegalArgumentException if [name] is blank
     * @throws WalletException.IoError if writing to disk fails
     */
    suspend fun createNew(name: String, password: CharArray) {
        require(name.isNotBlank()) { "Wallet name must not be blank" }
        try {
            val wallet = withContext(cpuDispatcher) {
                val w = Wallet.createNew(name)
                repository.save(w, password)
                w
            }
            _state.value = WalletState.Unlocked(
                wallet = wallet,
                logicalName = name,
            )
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
     * @throws IllegalArgumentException if [name] is blank or [wif] is invalid
     * @throws WalletException.IoError if writing to disk fails
     */
    suspend fun importFromWif(wif: CharArray, name: String, password: CharArray) {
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
                repository.save(w, password)
                w
            }
            _state.value = WalletState.Unlocked(
                wallet = wallet,
                logicalName = name,
            )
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
     * Writes the backup's encrypted content to disk, then attempts to
     * unlock it. If the password is wrong the written file is rolled back
     * (deleted) so it cannot corrupt subsequent app starts.
     *
     * @throws WalletException.DecryptionFailed if the password is wrong
     * @throws WalletException.IoError if writing fails
     */
    suspend fun restoreFromBackup(backup: io.gaelium.wallet.legacy.v100.backup.WalletBackupFile, password: CharArray) {
        try {
            val wallet = withContext(cpuDispatcher) {
                repository.saveRawEncrypted(backup.encryptedContent)
                try {
                    repository.load(password)
                } catch (e: Exception) {
                    repository.delete()
                    throw e
                }
            }
            _state.value = WalletState.Unlocked(
                wallet = wallet,
                logicalName = backup.walletName,
            )
        } finally {
            password.fill('\u0000')
        }
    }

    /**
     * Lock the wallet: clear the in-memory reference and revert to
     * [WalletState.Locked]. The persisted file on disk is untouched.
     */
    fun lock() {
        _state.value = WalletState.Locked
    }

    /** Internal setter for test/debug bootstrap. Not for production use. */
    @VisibleForTesting(otherwise = VisibleForTesting.NONE)
    internal fun forceState(newState: WalletState) {
        _state.value = newState
    }

    companion object {
        const val LEGACY_DEV_NAME = "legacy-dev"
    }
}
