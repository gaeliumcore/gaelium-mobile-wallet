package io.gaelium.wallet.legacy.v100.backup

import io.gaelium.wallet.legacy.v100.state.WalletState
import io.gaelium.wallet.legacy.v100.state.WalletStateHolder
import io.gaelium.wallet.legacy.v100.wallet.WalletRepository
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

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
     * @throws io.gaelium.wallet.legacy.v100.wallet.WalletException.NotFound if no file on disk
     */
    fun createBackup(): WalletBackupFile {
        val state = walletStateHolder.state.value
        check(state is WalletState.Unlocked) { "Wallet must be unlocked to export backup" }

        val encrypted = repository.loadRawEncrypted()
        return WalletBackupFile(
            exportedAt = Instant.now().toString(),
            walletName = state.logicalName,
            encryptedContent = encrypted,
        )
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
        require(backup.formatVersion == WalletBackupFile.CURRENT_FORMAT_VERSION) {
            "Unsupported backup version: ${backup.formatVersion}"
        }
        return backup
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
