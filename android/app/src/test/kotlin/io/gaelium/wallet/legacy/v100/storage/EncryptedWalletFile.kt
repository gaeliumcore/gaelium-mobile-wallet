package io.gaelium.wallet.legacy.v100.storage

import kotlinx.serialization.Serializable

/**
 * On-disk representation of an encrypted Gaelium wallet backup.
 *
 * Portable across platforms: any AES-256-GCM implementation with
 * PBKDF2WithHmacSHA256 can decrypt this file.
 *
 * All binary fields are base64 encoded so the file is safe to store
 * as JSON, send by email, paste into a text field, etc.
 *
 * @property version schema version, currently 1
 * @property cipher symmetric cipher, currently "AES-256-GCM"
 * @property kdf key derivation function, currently "PBKDF2WithHmacSHA256"
 * @property kdfIterations PBKDF2 iteration count (600_000 as of 2026)
 * @property salt base64-encoded 16-byte salt for KDF
 * @property iv base64-encoded 12-byte initialization vector for GCM
 * @property ciphertext base64-encoded encrypted payload (WIF list JSON)
 */
@Serializable
data class EncryptedWalletFile(
    val version: Int = 1,
    val cipher: String = "AES-256-GCM",
    val kdf: String = "PBKDF2WithHmacSHA256",
    val kdfIterations: Int = 600_000,
    val salt: String,
    val iv: String,
    val ciphertext: String,
)

/**
 * The plaintext content of an encrypted wallet, before serialization.
 *
 * Currently a bare list of WIF private keys. Additional fields (labels,
 * timestamps, etc.) may be added later, in which case the schema will
 * bump [EncryptedWalletFile.version].
 */
@Serializable
data class WalletPlaintext(
    val version: Int = 1,
    val keys: List<String>,
) {
    override fun toString(): String =
        "WalletPlaintext(version=$version, keyCount=${keys.size})"
}
