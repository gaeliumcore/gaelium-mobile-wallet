package io.gaelium.wallet.backup

import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.wallet.WalletRepository
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Where an export is written, and read back to check it. */
interface BackupDestination {
    fun openForWrite(): java.io.OutputStream?
    fun openForRead(): java.io.InputStream?
}

/**
 * Creates encrypted wallet backup files in the `.gaelium-wallet` format.
 *
 * The backup contains only already-encrypted content — no password or
 * WIF is ever exposed. The user's password is required to restore.
 */
class WalletBackupService(
    baseDir: File,
    private val walletStateHolder: WalletStateHolder,
) {
    private val repository = WalletRepository(baseDir)

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    /**
     * Build a [WalletBackupFile] from the current persisted wallet.
     *
     * @throws IllegalStateException if the wallet is not unlocked
     * @throws io.gaelium.wallet.wallet.WalletException.NotFound if no file on disk
     */
    fun createBackup(): WalletBackupFile {
        val state = walletStateHolder.state.value
        check(state is WalletState.Unlocked) { "Wallet must be unlocked to export backup" }

        val encrypted = repository.loadRawEncrypted()
        // Version 1 for one account (exactly the v1.0.0 format), version 2
        // from two accounts on.
        val formatVersion = if (state.wallet.accountCount >= 2) {
            WalletBackupFile.MULTI_ACCOUNT_FORMAT_VERSION
        } else {
            WalletBackupFile.CURRENT_FORMAT_VERSION
        }
        return WalletBackupFile(
            formatVersion = formatVersion,
            exportedAt = Instant.now().toString(),
            walletName = state.logicalName,
            encryptedContent = encrypted,
        )
    }

    /**
     * [createBackup], after decrypting its content in memory with [password]
     * first: keys read and checked, and the same accounts as the open wallet.
     * The decrypted copy is wiped at once. [password] is zeroed.
     *
     * @throws io.gaelium.wallet.wallet.WalletException.DecryptionFailed if the password is wrong
     * @throws IllegalStateException if the stored wallet is not the open one
     */
    fun createVerifiedBackup(password: CharArray): WalletBackupFile {
        try {
            val backup = createBackup()
            val open = (walletStateHolder.state.value as? WalletState.Unlocked)?.wallet
                ?: throw IllegalStateException("Wallet must be unlocked to export backup")
            val decrypted = repository.decodeVerified(backup.encryptedContent, password)
            try {
                check(decrypted.allAddresses() == open.allAddresses()) { "The stored wallet is not the open wallet" }
            } finally {
                decrypted.wipe()
            }
            return backup
        } finally {
            password.fill('\u0000')
        }
    }

    /**
     * Parse a JSON string into a [WalletBackupFile], validating the format
     * magic and version.
     *
     * @throws IllegalArgumentException if the JSON is invalid, the format
     *         magic doesn't match, or the version is unsupported
     */
    fun parseBackup(jsonString: String): WalletBackupFile {
        val backup = try {
            json.decodeFromString(WalletBackupFile.serializer(), jsonString)
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid backup file", e)
        }
        require(backup.format == WalletBackupFile.FORMAT_MAGIC) {
            "Invalid backup format: ${backup.format}"
        }
        require(backup.formatVersion in WalletBackupFile.SUPPORTED_FORMAT_VERSIONS) {
            "Unsupported backup version: ${backup.formatVersion}"
        }
        return backup
    }

    companion object {
        /**
         * Largest backup file read. A real backup is a few kilobytes
         * (20 keys at most); reading an arbitrary file whole could exhaust
         * the memory.
         */
        const val MAX_BACKUP_BYTES = 1024 * 1024

        /**
         * Read a picked backup file, at most [MAX_BACKUP_BYTES].
         * @return the text, or null if the file is larger
         */
        fun readBackupText(input: java.io.InputStream): String? =
            readBounded(input)?.let { String(it, Charsets.UTF_8) }

        /** At most [MAX_BACKUP_BYTES] bytes of [input], or null if it holds more. */
        fun readBounded(input: java.io.InputStream): ByteArray? {
            // Manual loop: InputStream.readNBytes needs API 33 (minSdk is 26).
            val buffer = ByteArray(MAX_BACKUP_BYTES + 1)
            var length = 0
            while (length < buffer.size) {
                val n = input.read(buffer, length, buffer.size - length)
                if (n < 0) break
                length += n
            }
            if (length > MAX_BACKUP_BYTES) return null
            return buffer.copyOf(length)
        }
    }

    /**
     * Writes [bytes] through [destination], closes it, opens the file again
     * and reads it whole. True only if every byte read back equals
     * what was written: a truncated, empty, longer or unreadable file is
     * false. Write errors are thrown.
     */
    fun writeAndVerify(bytes: ByteArray, destination: BackupDestination): Boolean {
        val out = destination.openForWrite() ?: throw java.io.IOException("The file could not be opened")
        out.use { it.write(bytes) }
        val readBack = try {
            destination.openForRead()?.use { readBounded(it) }
        } catch (_: Exception) {
            null
        } ?: return false
        return readBack.contentEquals(bytes)
    }

    /** Serialize a backup to pretty-printed JSON. */
    fun serializeBackup(backup: WalletBackupFile): String =
        json.encodeToString(WalletBackupFile.serializer(), backup)

    /**
     * Suggest a filename for the backup.
     * Format: `gaelium-wallet-<name>-<yyyyMMdd>.gaelium-wallet`
     */
    fun suggestFilename(walletName: String): String {
        val sanitized = walletName
            .replace(Regex("[^a-zA-Z0-9-]"), "-")
            .replace(Regex("-+"), "-")
            .trim('-')
            .ifEmpty { "wallet" }
        val date = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
        return "gaelium-wallet-$sanitized-$date.gaelium-wallet"
    }
}
