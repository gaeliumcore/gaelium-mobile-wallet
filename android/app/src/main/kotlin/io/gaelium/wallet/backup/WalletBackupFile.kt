package io.gaelium.wallet.backup

import io.gaelium.wallet.storage.EncryptedWalletFile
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
        /**
         * One account: the v1.0.0 format, unchanged, readable by v1.0.0 and
         * by the current iOS wallet.
         */
        const val CURRENT_FORMAT_VERSION = 1

        /**
         * Two accounts or more. Only a change of THIS envelope makes
         * v1.0.0 (and the current iOS wallet) refuse the file at selection,
         * before writing anything; inside a version 1 envelope, v1.0.0 would
         * import one account and silently ignore the others.
         */
        const val MULTI_ACCOUNT_FORMAT_VERSION = 2

        val SUPPORTED_FORMAT_VERSIONS = setOf(CURRENT_FORMAT_VERSION, MULTI_ACCOUNT_FORMAT_VERSION)
    }
}
