package io.gaelium.wallet.backup

import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WalletBackupServiceTest {

    @get:Rule val tmp = TemporaryFolder()

    private lateinit var holder: WalletStateHolder
    private lateinit var service: WalletBackupService

    @Before
    fun setup() {
        holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        service = WalletBackupService(tmp.root, holder)
    }

    @Test
    fun `createBackup produces valid WalletBackupFile with correct format`() = runBlocking {
        holder.createNew("test-wallet", "password1234".toCharArray())

        val backup = service.createBackup()

        assertEquals(WalletBackupFile.FORMAT_MAGIC, backup.format)
        assertEquals(WalletBackupFile.CURRENT_FORMAT_VERSION, backup.formatVersion)
        assertEquals("test-wallet", backup.walletName)
        assertTrue(backup.exportedAt.isNotEmpty())
        assertEquals("AES-256-GCM", backup.encryptedContent.cipher)
    }

    @Test
    fun `serializeBackup produces valid JSON that round-trips`() = runBlocking {
        holder.createNew("roundtrip", "password1234".toCharArray())

        val backup = service.createBackup()
        val jsonString = service.serializeBackup(backup)
        val parsed = Json.decodeFromString(WalletBackupFile.serializer(), jsonString)

        assertEquals(backup.format, parsed.format)
        assertEquals(backup.formatVersion, parsed.formatVersion)
        assertEquals(backup.walletName, parsed.walletName)
        assertEquals(backup.exportedAt, parsed.exportedAt)
        assertEquals(backup.encryptedContent.salt, parsed.encryptedContent.salt)
        assertEquals(backup.encryptedContent.iv, parsed.encryptedContent.iv)
        assertEquals(backup.encryptedContent.ciphertext, parsed.encryptedContent.ciphertext)
    }

    @Test
    fun `suggestFilename sanitizes special chars`() {
        val filename = service.suggestFilename("My Wallet!@#\$%")
        assertTrue("Should start with gaelium-wallet-", filename.startsWith("gaelium-wallet-"))
        assertTrue("Should end with .gaelium-wallet", filename.endsWith(".gaelium-wallet"))
        assertTrue("Should not contain spaces", !filename.contains(" "))
        assertTrue("Should not contain special chars", !filename.contains("!"))
    }

    @Test
    fun `createBackup on Locked state throws`() {
        assertThrows(IllegalStateException::class.java) {
            service.createBackup()
        }
        assertEquals(WalletState.Locked, holder.state.value)
    }

    @Test
    fun `parseBackup returns valid WalletBackupFile from correct JSON`() = runBlocking {
        holder.createNew("parse-test", "password1234".toCharArray())
        val backup = service.createBackup()
        val jsonString = service.serializeBackup(backup)

        val parsed = service.parseBackup(jsonString)

        assertEquals(WalletBackupFile.FORMAT_MAGIC, parsed.format)
        assertEquals(WalletBackupFile.CURRENT_FORMAT_VERSION, parsed.formatVersion)
        assertEquals("parse-test", parsed.walletName)
    }

    @Test
    fun `parseBackup throws on wrong format magic`() {
        val badJson = """{"format":"NOT-GAELIUM","formatVersion":1,"exportedAt":"x","walletName":"w","encryptedContent":{"version":1,"cipher":"AES-256-GCM","kdf":"PBKDF2WithHmacSHA256","kdfIterations":600000,"salt":"aa","iv":"bb","ciphertext":"cc"}}"""
        assertThrows(IllegalArgumentException::class.java) {
            service.parseBackup(badJson)
        }
    }

    @Test
    fun `parseBackup throws on unsupported version`() {
        val badJson = """{"format":"GAELIUM-WALLET-BACKUP","formatVersion":99,"exportedAt":"x","walletName":"w","encryptedContent":{"version":1,"cipher":"AES-256-GCM","kdf":"PBKDF2WithHmacSHA256","kdfIterations":600000,"salt":"aa","iv":"bb","ciphertext":"cc"}}"""
        assertThrows(IllegalArgumentException::class.java) {
            service.parseBackup(badJson)
        }
    }

    @Test
    fun `parseBackup throws on invalid JSON`() {
        assertThrows(IllegalArgumentException::class.java) {
            service.parseBackup("not json at all")
        }
    }
}
