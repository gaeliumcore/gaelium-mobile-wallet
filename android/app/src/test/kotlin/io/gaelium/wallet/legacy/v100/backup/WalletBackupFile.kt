package io.gaelium.wallet.legacy.v100.backup

import io.gaelium.wallet.legacy.v100.storage.EncryptedWalletFile
import kotlinx.serialization.Serializable

/**
 * Portable backup wrapper for an encrypted Gaelium wallet.
 *
 * The file extension is `.gaelium-wallet`. The content is JSON with a
 * magic header, format version, metadata, and the already-encrypted
 * wallet payload. No secrets are exposed — the user's password is
 * required to restore.
 */
@Serializable
data class WalletBackupFile(
    val format: String = FORMAT_MAGIC,
    val formatVersion: Int = CURRENT_FORMAT_VERSION,
    val exportedAt: String,
    val walletName: String,
    val encryptedContent: EncryptedWalletFile,
) {
    override fun toString(): String =
        "WalletBackupFile(name=$walletName, version=$formatVersion, exportedAt=$exportedAt)"

    companion object {
        const val FORMAT_MAGIC = "GAELIUM-WALLET-BACKUP"
        const val CURRENT_FORMAT_VERSION = 1
    }
}
