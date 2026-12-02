package io.gaelium.wallet.legacy.v100.wallet

import io.gaelium.wallet.legacy.v100.storage.EncryptedWalletFile
import io.gaelium.wallet.legacy.v100.storage.WalletCrypto
import io.gaelium.wallet.legacy.v100.storage.WalletCryptoException
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Loads and saves the encrypted default wallet from a filesystem
 * directory (typically the app's private files directory on Android,
 * or a temp dir in JVM tests).
 *
 * The wallet lives at <baseDir>/wallets/default.wallet as an encrypted
 * JSON blob (produced by WalletCrypto).
 *
 * Multi-wallet support is out of scope for v0. The file name is fixed
 * to "default.wallet" for now.
 */
class WalletRepository(private val baseDir: File) {

    private val walletDir: File = File(baseDir, WALLET_DIR).also { it.mkdirs() }
    private val walletFile: File = File(walletDir, DEFAULT_WALLET_FILENAME)

    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
    }

    /** True if a persisted wallet exists on disk. */
    fun exists(): Boolean = walletFile.exists() && walletFile.length() > 0

    /**
     * Save the current wallet, encrypted with [password].
     *
     * Overwrites any existing default.wallet.
     */
    fun save(wallet: Wallet, password: CharArray) {
        val snapshot = wallet.toSnapshot()
        val plaintextJson = json.encodeToString(WalletSnapshot.serializer(), snapshot)
        val encrypted = WalletCrypto.encrypt(listOf(plaintextJson), password)
        val encryptedJson = WalletCrypto.toJson(encrypted)

        try {
            walletFile.writeText(encryptedJson, Charsets.UTF_8)
        } catch (e: Exception) {
            throw WalletException.IoError(e)
        }
    }

    /**
     * Load and decrypt the persisted wallet using [password].
     *
     * @throws WalletException.NotFound if no wallet file exists
     * @throws WalletException.DecryptionFailed if password is wrong or file corrupted
     * @throws WalletException.UnsupportedVersion if schema is too new/old
     */
    fun load(password: CharArray): Wallet {
        if (!exists()) throw WalletException.NotFound()

        val encryptedJson = try {
            walletFile.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            throw WalletException.IoError(e)
        }

        val encrypted = WalletCrypto.fromJson(encryptedJson)

        val plaintextList = try {
            WalletCrypto.decrypt(encrypted, password)
        } catch (e: WalletCryptoException.WrongPassword) {
            throw WalletException.DecryptionFailed(e)
        } catch (e: Exception) {
            throw WalletException.DecryptionFailed(e)
        }

        require(plaintextList.size == 1) {
            "Wallet file must contain exactly one entry"
        }
        val snapshot = try {
            json.decodeFromString(WalletSnapshot.serializer(), plaintextList[0])
        } catch (e: Exception) {
            throw WalletException.UnsupportedVersion(-1)
        }

        return try {
            Wallet.fromSnapshot(snapshot)
        } catch (e: IllegalArgumentException) {
            throw WalletException.UnsupportedVersion(snapshot.version)
        }
    }

    /**
     * Read the encrypted wallet file from disk without decrypting.
     * Used for backup export — the encrypted content is safe to share.
     *
     * @throws WalletException.NotFound if no wallet file exists
     * @throws WalletException.IoError if reading fails
     */
    fun loadRawEncrypted(): EncryptedWalletFile {
        if (!exists()) throw WalletException.NotFound()
        val encryptedJson = try {
            walletFile.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            throw WalletException.IoError(e)
        }
        return WalletCrypto.fromJson(encryptedJson)
    }

    /**
     * Write an already-encrypted wallet file to disk without re-encrypting.
     * Used by restore-from-backup to write the backup's encrypted content
     * directly.
     *
     * Overwrites any existing default.wallet.
     */
    fun saveRawEncrypted(encrypted: EncryptedWalletFile) {
        val encryptedJson = WalletCrypto.toJson(encrypted)
        try {
            walletFile.writeText(encryptedJson, Charsets.UTF_8)
        } catch (e: Exception) {
            throw WalletException.IoError(e)
        }
    }

    /**
     * Delete the persisted wallet. Irreversible.
     */
    fun delete() {
        if (walletFile.exists()) {
            walletFile.delete()
        }
    }

    companion object {
        const val WALLET_DIR = "wallets"
        const val DEFAULT_WALLET_FILENAME = "default.wallet"
    }
}
