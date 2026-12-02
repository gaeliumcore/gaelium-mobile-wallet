package io.gaelium.wallet.storage

import kotlinx.serialization.json.Json
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypt and decrypt Gaelium wallet backups with a user password.
 *
 * The scheme is intentionally simple and standard:
 *   - Derive a 256-bit AES key from the password with PBKDF2-HMAC-SHA256
 *   - Encrypt the wallet plaintext with AES-256-GCM (authenticated)
 *   - Store salt, IV and ciphertext in an [EncryptedWalletFile]
 *
 * Any change in the encryption scheme must bump EncryptedWalletFile.version
 * and be backward compatible for decryption.
 */
object WalletCrypto {

    private const val KEY_LENGTH_BITS = 256
    private const val SALT_LENGTH_BYTES = 16
    private const val IV_LENGTH_BYTES = 12
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val PBKDF2_ITERATIONS = 600_000

    /**
     * Bounds for the iteration count READ FROM A FILE, the same as iOS
     * (EncryptedWalletFile.minKdfIterations / maxKdfIterations). The value
     * is not authenticated before the derivation runs: unbounded, a hostile
     * file could make PBKDF2 run for hours (frozen app), and zero or a
     * negative value is not a valid count. Checked BEFORE any decoding or
     * derivation.
     */
    const val MIN_KDF_ITERATIONS = 1
    const val MAX_KDF_ITERATIONS = 10_000_000

    /** Number of key derivations run so far (test proof that a refusal derives nothing). */
    internal val keyDerivations = java.util.concurrent.atomic.AtomicLong()

    private val random = SecureRandom()

    private val json = Json {
        prettyPrint = false
        encodeDefaults = true
    }

    /**
     * Encrypt a list of WIF private keys under [password].
     *
     * @param wifs the private keys to encrypt (as produced by GaeliumKey.privateKeyWif)
     * @param password the user's chosen password (never stored)
     * @return the [EncryptedWalletFile] ready to serialize to JSON
     */
    fun encrypt(wifs: List<String>, password: CharArray): EncryptedWalletFile {
        val salt = ByteArray(SALT_LENGTH_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_LENGTH_BYTES).also { random.nextBytes(it) }

        val key = deriveKey(password, salt)

        val plaintext = WalletPlaintext(keys = wifs)
        val plaintextBytes = json.encodeToString(WalletPlaintext.serializer(), plaintext)
            .toByteArray(Charsets.UTF_8)

        val ciphertextBytes = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv),
            )
            cipher.doFinal(plaintextBytes)
        } finally {
            wipe(key, WIPED_AES_KEY)
            wipe(plaintextBytes, WIPED_PLAINTEXT)
        }

        return EncryptedWalletFile(
            salt = Base64.getEncoder().encodeToString(salt),
            iv = Base64.getEncoder().encodeToString(iv),
            ciphertext = Base64.getEncoder().encodeToString(ciphertextBytes),
        )
    }

    /**
     * Decrypt a wallet file with the given [password].
     *
     * @throws IllegalArgumentException if the file is malformed
     * @throws WalletCryptoException.WrongPassword if the password is incorrect
     *   (GCM authentication tag mismatch)
     * @throws WalletCryptoException.UnsupportedFormat if the file uses a
     *   cipher/kdf/version we do not support
     * @return the list of WIF private keys
     */
    fun decrypt(file: EncryptedWalletFile, password: CharArray): List<String> {
        if (file.version != 1) {
            throw WalletCryptoException.UnsupportedFormat(
                "Unsupported wallet file version: ${file.version} (this code handles version 1)",
            )
        }
        if (file.cipher != "AES-256-GCM") {
            throw WalletCryptoException.UnsupportedFormat(
                "Unsupported cipher: ${file.cipher}",
            )
        }
        if (file.kdf != "PBKDF2WithHmacSHA256") {
            throw WalletCryptoException.UnsupportedFormat(
                "Unsupported KDF: ${file.kdf}",
            )
        }
        if (file.kdfIterations !in MIN_KDF_ITERATIONS..MAX_KDF_ITERATIONS) {
            throw WalletCryptoException.InvalidKdfIterations(file.kdfIterations)
        }

        val salt = Base64.getDecoder().decode(file.salt)
        val iv = Base64.getDecoder().decode(file.iv)
        val ciphertext = Base64.getDecoder().decode(file.ciphertext)

        val key = deriveKey(password, salt, file.kdfIterations)

        val plaintextBytes = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv),
            )
            cipher.doFinal(ciphertext)
        } catch (e: javax.crypto.AEADBadTagException) {
            throw WalletCryptoException.WrongPassword(
                "Decryption failed: wrong password or corrupted wallet",
            )
        } catch (e: Exception) {
            throw WalletCryptoException.WrongPassword(
                "Decryption failed: wrong password or corrupted wallet (${e.javaClass.simpleName})",
            )
        } finally {
            wipe(key, WIPED_AES_KEY)
        }

        return try {
            val plaintextJson = String(plaintextBytes, Charsets.UTF_8)
            json.decodeFromString(WalletPlaintext.serializer(), plaintextJson).keys
        } finally {
            wipe(plaintextBytes, WIPED_PLAINTEXT)
        }
    }

    internal const val WIPED_AES_KEY = "aes-key"
    internal const val WIPED_PLAINTEXT = "plaintext"

    /**
     * Test seam: receives every array right AFTER it was zeroed (label,
     * array). Never set by the application.
     */
    @Volatile
    internal var wipeObserver: ((String, ByteArray) -> Unit)? = null

    /**
     * Zero a secret array as soon as it is no longer needed. What this
     * cannot reach (documented limits): the copy inside SecretKeySpec and
     * inside the provider's SecretKey (destroy() is not supported by the
     * JDK/Android implementations), and the Strings built from the
     * plaintext (immutable).
     */
    private fun wipe(bytes: ByteArray, label: String) {
        bytes.fill(0)
        wipeObserver?.invoke(label, bytes)
    }

    /**
     * Serialize an EncryptedWalletFile to a portable JSON string.
     */
    fun toJson(file: EncryptedWalletFile): String =
        json.encodeToString(EncryptedWalletFile.serializer(), file)

    /**
     * Deserialize a portable JSON string back into an EncryptedWalletFile.
     */
    fun fromJson(jsonString: String): EncryptedWalletFile =
        json.decodeFromString(EncryptedWalletFile.serializer(), jsonString)

    private fun deriveKey(
        password: CharArray,
        salt: ByteArray,
        iterations: Int = PBKDF2_ITERATIONS,
    ): ByteArray {
        keyDerivations.incrementAndGet()
        val spec = PBEKeySpec(password, salt, iterations, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}

sealed class WalletCryptoException(message: String) : Exception(message) {
    class WrongPassword(message: String) : WalletCryptoException(message)
    class UnsupportedFormat(message: String) : WalletCryptoException(message)

    /** kdfIterations read from the file is outside the accepted bounds. */
    class InvalidKdfIterations(iterations: Int) :
        WalletCryptoException("kdfIterations $iterations outside ${WalletCrypto.MIN_KDF_ITERATIONS}..${WalletCrypto.MAX_KDF_ITERATIONS}")
}
