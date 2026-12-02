package io.gaelium.wallet.legacy.v100.wallet

/**
 * Typed errors from the Wallet persistence layer.
 */
sealed class WalletException(message: String, cause: Throwable? = null) :
    Exception(message, cause) {

    /** No wallet file exists at the expected path. */
    class NotFound(message: String = "No wallet file found") :
        WalletException(message)

    /** The wallet file exists but decryption failed (wrong password or corruption). */
    class DecryptionFailed(cause: Throwable) :
        WalletException("Failed to decrypt wallet", cause)

    /** The wallet file exists but its schema is not supported. */
    class UnsupportedVersion(version: Int) :
        WalletException("Unsupported wallet schema version: $version")

    /** Filesystem I/O error. */
    class IoError(cause: Throwable) :
        WalletException("Wallet I/O error", cause)
}
