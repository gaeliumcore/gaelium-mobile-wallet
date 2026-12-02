package io.gaelium.wallet.wallet

import io.gaelium.wallet.storage.EncryptedWalletFile
import io.gaelium.wallet.storage.WalletCrypto
import io.gaelium.wallet.storage.WalletCryptoException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Loads and saves the encrypted default wallet from a filesystem
 * directory (typically the app's private files directory on Android,
 * or a temp dir in JVM tests).
 *
 * The wallet lives at <baseDir>/wallets/default.wallet as an encrypted
 * JSON blob (produced by WalletCrypto). The file format is unchanged
 * from v1.0.0; only the way it is written changed.
 *
 * Safety rules enforced here (no screen can bypass them):
 *  - Every write is atomic: content goes to a ".tmp" file in the same
 *    directory, is fsync'ed, then renamed over the target. A crash at any
 *    moment leaves either the old file intact or the new one complete.
 *    Leftover ".tmp" files are never read.
 *  - Nothing in this class deletes a wallet. A failed load, a wrong
 *    password or a corrupted file never modifies anything on disk.
 *  - The ordinary [save] refuses to overwrite an existing wallet
 *    ([WalletException.AlreadyExists]). Replacing one requires the
 *    explicit [replace] / [writeRawEncrypted] with replaceExisting = true,
 *    and always keeps the replaced wallet as previous.wallet (one copy,
 *    the most recent), which [swapWithPrevious] can bring back.
 */
class WalletRepository internal constructor(
    private val baseDir: File,
    private val faults: StorageFaults?,
) {

    constructor(baseDir: File) : this(baseDir, null)

    private val walletDir: File = File(baseDir, WALLET_DIR).also { it.mkdirs() }
    private val walletFile: File = File(walletDir, DEFAULT_WALLET_FILENAME)
    private val previousFile: File = File(walletDir, PREVIOUS_WALLET_FILENAME)
    private val swapPendingFile: File = File(walletDir, SWAP_PENDING_FILENAME)

    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
    }

    init {
        synchronized(LOCK) { recoverInterruptedSwap() }
    }

    /** True if a persisted wallet exists on disk. */
    fun exists(): Boolean = walletFile.exists() && walletFile.length() > 0

    /**
     * SHA-256 of the current wallet file bytes, or null if there is none.
     * Read-only; works even on a corrupted file. Used to bind a replacement
     * authorization to the exact wallet that the user confirmed replacing.
     */
    fun currentFileFingerprint(): ByteArray? {
        if (!exists()) return null
        return java.security.MessageDigest.getInstance("SHA-256").digest(readBytes(walletFile))
    }

    /** True if a previous (replaced) wallet is kept and can be swapped back. */
    fun hasPreviousWallet(): Boolean = previousFile.exists() && previousFile.length() > 0

    /**
     * Save a NEW wallet, encrypted with [password].
     *
     * @throws WalletException.AlreadyExists if a wallet is already stored;
     *         nothing is written in that case. Use [replace] to replace it.
     */
    fun save(wallet: Wallet, password: CharArray) {
        commit(encode(wallet, password), replaceExisting = false)
    }

    /**
     * Explicitly replace the stored wallet (if any) by [wallet]. The current
     * wallet is first copied to previous.wallet.
     */
    fun replace(wallet: Wallet, password: CharArray) {
        commit(encode(wallet, password), replaceExisting = true)
    }

    /**
     * Rewrite the stored wallet after an account change (rename, add,
     * delete), encrypted with [password]. Atomic like every write here:
     * a crash leaves either the old file or the new one, complete.
     * previous.wallet is NOT touched: it is kept for replacements only.
     *
     * @throws WalletException.NotFound if no wallet is stored
     */
    fun update(wallet: Wallet, password: CharArray) {
        val bytes = encode(wallet, password)
        synchronized(LOCK) {
            if (!exists()) throw WalletException.NotFound()
            io { writeAtomically(walletFile, bytes) }
        }
    }

    /**
     * Load and decrypt the persisted wallet using [password]. Never writes.
     *
     * @throws WalletException.NotFound if no wallet file exists
     * @throws WalletException.DecryptionFailed if the password is wrong
     *         (AES-GCM authentication failed)
     * @throws WalletException.Corrupted if the file is unreadable or its
     *         content is not a valid wallet
     * @throws WalletException.UnsupportedVersion if the schema is not supported
     */
    fun load(password: CharArray): Wallet {
        if (!exists()) throw WalletException.NotFound()
        return decodeVerified(loadRawEncrypted(), password)
    }

    /**
     * Fully decrypt and validate [encrypted] in memory (keys included),
     * without touching the disk. Used to verify a backup BEFORE it is
     * written, and by [load].
     */
    fun decodeVerified(encrypted: EncryptedWalletFile, password: CharArray): Wallet {
        val plaintextList = try {
            WalletCrypto.decrypt(encrypted, password)
        } catch (e: WalletCryptoException.WrongPassword) {
            throw WalletException.DecryptionFailed(e)
        } catch (e: WalletCryptoException.UnsupportedFormat) {
            throw WalletException.UnsupportedVersion(encrypted.version)
        } catch (e: WalletCryptoException.InvalidKdfIterations) {
            // Refused before any derivation: a damaged or hostile file.
            throw WalletException.Corrupted("Wallet file has invalid key derivation parameters", e)
        } catch (e: Exception) {
            // Invalid base64, IV of the wrong size, unreadable payload...
            throw WalletException.Corrupted("Wallet data is unreadable", e)
        }

        if (plaintextList.size != 1) {
            throw WalletException.Corrupted("Wallet file must contain exactly one entry")
        }
        val snapshot = try {
            json.decodeFromString(WalletSnapshot.serializer(), plaintextList[0])
        } catch (e: Exception) {
            throw WalletException.Corrupted("Wallet content is not a valid wallet", e)
        }
        if (snapshot.version != Wallet.SCHEMA_VERSION) {
            throw WalletException.UnsupportedVersion(snapshot.version)
        }
        // Bounded BEFORE the keys are parsed (each one costs a curve operation).
        if (snapshot.wifs.size > Wallet.MAX_KEYS) {
            throw WalletException.Corrupted("Wallet holds more than ${Wallet.MAX_KEYS} keys")
        }
        if (snapshot.defaultReceiveIndex !in snapshot.wifs.indices ||
            snapshot.defaultChangeIndex !in snapshot.wifs.indices
        ) {
            throw WalletException.Corrupted("Wallet key index out of range")
        }
        return try {
            Wallet.fromSnapshot(snapshot)
        } catch (e: IllegalArgumentException) {
            throw WalletException.Corrupted("Wallet keys are invalid", e)
        }
    }

    /**
     * Read the encrypted wallet file from disk without decrypting.
     * Used for backup export: the encrypted content is safe to share.
     *
     * @throws WalletException.NotFound if no wallet file exists
     * @throws WalletException.IoError if reading fails
     * @throws WalletException.Corrupted if the file is not a valid envelope
     */
    fun loadRawEncrypted(): EncryptedWalletFile {
        if (!exists()) throw WalletException.NotFound()
        return parseEnvelope(readBytes(walletFile))
    }

    /**
     * Write an already-encrypted wallet (restore from backup). The caller
     * must have verified it with [decodeVerified] first.
     *
     * @param replaceExisting must be true to replace a stored wallet; the
     *        replaced wallet is kept as previous.wallet.
     * @throws WalletException.AlreadyExists if a wallet is stored and
     *         [replaceExisting] is false; nothing is written.
     */
    fun writeRawEncrypted(encrypted: EncryptedWalletFile, replaceExisting: Boolean) {
        commit(WalletCrypto.toJson(encrypted).toByteArray(Charsets.UTF_8), replaceExisting)
    }

    /**
     * Exchange the current wallet and the previous one. Reversible: calling
     * it twice restores the initial situation. Crash-safe: see
     * [recoverInterruptedSwap].
     *
     * @throws WalletException.NoPreviousWallet if there is none
     */
    fun swapWithPrevious() {
        synchronized(LOCK) {
            if (!hasPreviousWallet()) throw WalletException.NoPreviousWallet()
            io {
                val previousBytes = previousFile.readBytes()
                if (exists()) {
                    // 1. Commit a copy of the current wallet aside.
                    writeAtomically(swapPendingFile, walletFile.readBytes())
                    faults?.at(StorageFaults.Step.SWAP_PENDING_WRITTEN)
                    // 2. The previous wallet becomes the current one.
                    writeAtomically(walletFile, previousBytes)
                    faults?.at(StorageFaults.Step.SWAP_CURRENT_WRITTEN)
                    // 3. The old current wallet becomes the previous one.
                    moveAtomically(swapPendingFile, previousFile)
                } else {
                    // No current wallet: bring the previous back, keep the copy.
                    writeAtomically(walletFile, previousBytes)
                }
            }
        }
    }

    // ---- internals ----

    private fun encode(wallet: Wallet, password: CharArray): ByteArray {
        val snapshot = wallet.toSnapshot()
        val plaintextJson = json.encodeToString(WalletSnapshot.serializer(), snapshot)
        val encrypted = WalletCrypto.encrypt(listOf(plaintextJson), password)
        return WalletCrypto.toJson(encrypted).toByteArray(Charsets.UTF_8)
    }

    private fun commit(newBytes: ByteArray, replaceExisting: Boolean) {
        synchronized(LOCK) {
            if (exists()) {
                if (!replaceExisting) throw WalletException.AlreadyExists()
                io {
                    // Keep the replaced wallet, encrypted as it is.
                    writeAtomically(previousFile, walletFile.readBytes())
                }
                faults?.at(StorageFaults.Step.PREVIOUS_SAVED)
            }
            io { writeAtomically(walletFile, newBytes) }
        }
    }

    /**
     * A swap interrupted between its steps left swap.pending behind.
     *  - swap.pending identical to default.wallet: step 2 never happened,
     *    the files are as before the swap; swap.pending is an exact copy of
     *    the current wallet and is the only file this class ever removes.
     *  - otherwise step 2 happened: finish step 3.
     */
    private fun recoverInterruptedSwap() {
        if (!swapPendingFile.exists()) return
        io {
            val pending = swapPendingFile.readBytes()
            if (walletFile.exists() && walletFile.readBytes().contentEquals(pending)) {
                Files.delete(swapPendingFile.toPath())
            } else {
                moveAtomically(swapPendingFile, previousFile)
            }
        }
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, target.name + TMP_SUFFIX)
        FileOutputStream(tmp).use { out ->
            val half = bytes.size / 2
            out.write(bytes, 0, half)
            faults?.at(StorageFaults.Step.PARTIAL_WRITE)
            out.write(bytes, half, bytes.size - half)
            out.flush()
            out.fd.sync()
        }
        faults?.at(StorageFaults.Step.BEFORE_RENAME)
        moveAtomically(tmp, target)
    }

    private fun moveAtomically(source: File, target: File) {
        Files.move(
            source.toPath(),
            target.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
    }

    private fun readBytes(file: File): ByteArray = io { file.readBytes() }

    private fun parseEnvelope(bytes: ByteArray): EncryptedWalletFile = try {
        WalletCrypto.fromJson(String(bytes, Charsets.UTF_8))
    } catch (e: Exception) {
        throw WalletException.Corrupted("Wallet file is not readable", e)
    }

    private inline fun <T> io(block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw WalletException.IoError(e)
    }

    companion object {
        const val WALLET_DIR = "wallets"
        const val DEFAULT_WALLET_FILENAME = "default.wallet"
        const val PREVIOUS_WALLET_FILENAME = "previous.wallet"
        internal const val SWAP_PENDING_FILENAME = "swap.pending"
        internal const val TMP_SUFFIX = ".tmp"

        /** Serializes every write and swap across repository instances. */
        private val LOCK = Any()
    }
}

/**
 * Test-only fault injection: lets JVM tests simulate a crash (by throwing)
 * at each step of a write. Always null in production.
 */
internal fun interface StorageFaults {
    enum class Step { PARTIAL_WRITE, BEFORE_RENAME, PREVIOUS_SAVED, SWAP_PENDING_WRITTEN, SWAP_CURRENT_WRITTEN }

    fun at(step: Step)
}
