package io.gaelium.wallet.legacy.v100.storage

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

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv),
        )
        val ciphertextBytes = cipher.doFinal(plaintextBytes)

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

        val salt = Base64.getDecoder().decode(file.salt)
        val iv = Base64.getDecoder().decode(file.iv)
        val ciphertext = Base64.getDecoder().decode(file.ciphertext)

        val key = deriveKey(password, salt, file.kdfIterations)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv),
        )
        val plaintextBytes = try {
            cipher.doFinal(ciphertext)
        } catch (e: javax.crypto.AEADBadTagException) {
            throw WalletCryptoException.WrongPassword(
                "Decryption failed: wrong password or corrupted wallet",
            )
        } catch (e: Exception) {
            throw WalletCryptoException.WrongPassword(
                "Decryption failed: wrong password or corrupted wallet (${e.javaClass.simpleName})",
            )
        }

        val plaintextJson = String(plaintextBytes, Charsets.UTF_8)
        val plaintext = json.decodeFromString(WalletPlaintext.serializer(), plaintextJson)
        return plaintext.keys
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
}
