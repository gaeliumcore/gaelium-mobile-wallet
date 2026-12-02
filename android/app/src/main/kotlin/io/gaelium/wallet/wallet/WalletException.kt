package io.gaelium.wallet.wallet

/**
 * Typed errors from the Wallet persistence layer.
 */
sealed class WalletException(message: String, cause: Throwable? = null) :
    Exception(message, cause) {

    /** No wallet file exists at the expected path. */
    class NotFound(message: String = "No wallet file found") :
        WalletException(message)

    /**
     * Decryption was refused: wrong password. With AES-GCM a byte damaged
     * inside the ciphertext gives the same authentication failure and
     * cannot be told apart; structural damage is reported as [Corrupted].
     */
    class DecryptionFailed(cause: Throwable) :
        WalletException("Failed to decrypt wallet", cause)

    /** The wallet data is unreadable or is not a valid wallet. Nothing was written. */
    class Corrupted(message: String, cause: Throwable? = null) :
        WalletException(message, cause)

    /**
     * A wallet is already stored and the operation was not an explicit
     * replacement. Nothing was written.
     */
    class AlreadyExists(message: String = "A wallet already exists; replacing it must be explicit") :
        WalletException(message)

    /** No previous wallet is kept, so there is nothing to swap back. */
    class NoPreviousWallet(message: String = "No previous wallet is kept") :
        WalletException(message)

    /** The wallet already holds [limit] accounts. Nothing was written. */
    class AccountLimitReached(val limit: Int) :
        WalletException("A wallet holds at most $limit accounts")

    /** This key is already account [existingIndex] + 1. Nothing was written. */
    class DuplicateAccount(val existingIndex: Int) :
        WalletException("This key is already in the wallet (account ${existingIndex + 1})")

    /** The last account cannot be deleted. Nothing was written. */
    class LastAccount(message: String = "The last account cannot be deleted") :
        WalletException(message)

    /** The wallet file exists but its schema is not supported. */
    class UnsupportedVersion(version: Int) :
        WalletException("Unsupported wallet schema version: $version")

    /** Filesystem I/O error. */
    class IoError(cause: Throwable) :
        WalletException("Wallet I/O error", cause)
}
