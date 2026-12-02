package io.gaelium.wallet.security.biometric

import java.io.File

/**
 * The wallet password encrypted by the biometric key: IV + ciphertext, in the
 * app's private files under `biometric/`, OUTSIDE `wallets/` (the only folder
 * moved by a phone-to-phone transfer). Keystore keys never leave the
 * phone, so a copied file would be useless anyway; it is not copied at all.
 */
class BiometricSecretFile(filesDir: File) {

    private val dir = File(filesDir, DIR)
    private val file = File(dir, FILE_NAME)

    /** Where the secret lives (tests check it is not under wallets/). */
    val path: File get() = file

    fun exists(): Boolean = file.isFile

    /** Writes atomically: a temporary file, then a rename. */
    fun save(iv: ByteArray, ciphertext: ByteArray) {
        require(iv.size in 1..255) { "Bad IV length" }
        dir.mkdirs()
        val tmp = File(dir, "$FILE_NAME.tmp")
        tmp.outputStream().use { out ->
            out.write(MAGIC)
            out.write(iv.size)
            out.write(iv)
            out.write(ciphertext)
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw java.io.IOException("Could not store the biometric secret")
        }
    }

    /** IV and ciphertext, or null if absent or malformed. */
    fun load(): Pair<ByteArray, ByteArray>? {
        if (!file.isFile) return null
        val bytes = file.readBytes()
        if (bytes.size < MAGIC.size + 2 || !bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) return null
        val ivLength = bytes[MAGIC.size].toInt() and 0xff
        val ivStart = MAGIC.size + 1
        if (ivLength == 0 || bytes.size <= ivStart + ivLength) return null
        return bytes.copyOfRange(ivStart, ivStart + ivLength) to bytes.copyOfRange(ivStart + ivLength, bytes.size)
    }

    fun delete() {
        file.delete()
        File(dir, "$FILE_NAME.tmp").delete()
    }

    companion object {
        const val DIR = "biometric"
        const val FILE_NAME = "unlock.bin"
        private val MAGIC = byteArrayOf('G'.code.toByte(), 'B'.code.toByte(), 'U'.code.toByte(), '1'.code.toByte())
    }
}
