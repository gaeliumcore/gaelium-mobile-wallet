package io.gaelium.wallet.backup

import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import io.gaelium.wallet.legacy.v100.backup.WalletBackupService as V100BackupService
import io.gaelium.wallet.legacy.v100.state.WalletState as V100WalletState
import io.gaelium.wallet.legacy.v100.state.WalletStateHolder as V100Holder

/**
 * Backups with accounts:
 * - ONE account: envelope version 1, exactly today's format, read and
 *   restored by the v1.0.0 code (test/legacy/v100: the files of commit
 *   f3961aa copied verbatim, only their package and import lines changed);
 * - TWO accounts or more: envelope version 2, which the v1.0.0 code
 *   refuses at file selection, before writing anything;
 * - v1.1.0 restores both and keeps every account and its name.
 * Keys generated on the fly: no real key.
 */
class BackupFormatTest {

    @get:Rule val tmp = TemporaryFolder()

    private val password = "backup format pw"

    /** A v1.1.0 wallet with [accounts] accounts, named, unlocked; returns its backup JSON. */
    private fun exportFrom(dir: File, accounts: Int): Pair<WalletStateHolder, String> = runBlocking {
        val holder = WalletStateHolder(dir, Dispatchers.Unconfined)
        holder.createNew("Main", password.toCharArray())
        for (i in 2..accounts) holder.addAccount(password.toCharArray(), "Account named $i")
        val service = WalletBackupService(dir, holder)
        holder to service.serializeBackup(service.createBackup())
    }

    private fun formatVersion(json: String) =
        Json.parseToJsonElement(json).jsonObject["formatVersion"]!!.jsonPrimitive.int

    @Test
    fun `one account - format version 1, read and restored by the v1_0_0 code`() = runBlocking {
        val (holder, json) = exportFrom(tmp.newFolder("src"), accounts = 1)
        assertEquals(1, formatVersion(json))
        val address = (holder.state.value as WalletState.Unlocked).wallet.addressOf(0)

        val v100Dir = tmp.newFolder("v100")
        val v100 = V100Holder(v100Dir, Dispatchers.Unconfined)
        val parsed = V100BackupService(v100Dir, v100).parseBackup(json)
        v100.restoreFromBackup(parsed, password.toCharArray())
        val restored = (v100.state.value as V100WalletState.Unlocked).wallet
        assertEquals(1, restored.keyCount)
        assertEquals(address, restored.defaultReceiveAddress)
        assertEquals("Main", restored.name)
    }

    @Test
    fun `three accounts - format version 2, refused by the v1_0_0 code without writing`() = runBlocking {
        val (_, json) = exportFrom(tmp.newFolder("src"), accounts = 3)
        assertEquals(2, formatVersion(json))

        // A v1.0.0 install that already holds a wallet.
        val v100Dir = tmp.newFolder("v100")
        val v100 = V100Holder(v100Dir, Dispatchers.Unconfined)
        v100.createNew("Existing", "existing pw".toCharArray())
        val stored = File(v100Dir, "wallets").listFiles()!!.associate { it.name to it.readBytes() }

        // v1.0.0 RestoreWalletViewModel.onFileSelected: parseBackup, any
        // exception -> "Invalid backup file", parsedBackup stays null, and
        // restore() then returns "No backup file loaded" without writing.
        try {
            V100BackupService(v100Dir, v100).parseBackup(json)
            fail("v1.0.0 must refuse a version 2 backup")
        } catch (e: IllegalArgumentException) {
            assertEquals("Unsupported backup version: 2", e.message)
        }
        val after = File(v100Dir, "wallets").listFiles()!!.associate { it.name to it.readBytes() }
        assertEquals(stored.keys, after.keys)
        stored.forEach { (name, bytes) -> assertArrayEquals(name, bytes, after.getValue(name)) }
    }

    @Test
    fun `v1_1_0 restores a version 2 backup with every account and its name`() = runBlocking {
        val (source, json) = exportFrom(tmp.newFolder("src"), accounts = 3)
        val expected = (source.state.value as WalletState.Unlocked).wallet.allAddresses()

        val dir = tmp.newFolder("dst")
        val holder = WalletStateHolder(dir, Dispatchers.Unconfined)
        val backup = WalletBackupService(dir, holder).parseBackup(json)
        holder.restoreFromBackup(backup, password.toCharArray())
        val w = (holder.state.value as WalletState.Unlocked).wallet
        assertEquals(expected, w.allAddresses())
        assertEquals(listOf("Main", "Account named 2", "Account named 3"), (0 until 3).map { w.accountName(it) })
    }

    @Test
    fun `round trips - version 1 and version 2 come back identical`() = runBlocking {
        for (accounts in listOf(1, 2, 5)) {
            val (source, json) = exportFrom(tmp.newFolder("rt-src-$accounts"), accounts)
            val srcWallet = (source.state.value as WalletState.Unlocked).wallet
            val dir = tmp.newFolder("rt-dst-$accounts")
            val holder = WalletStateHolder(dir, Dispatchers.Unconfined)
            val service = WalletBackupService(dir, holder)
            holder.restoreFromBackup(service.parseBackup(json), password.toCharArray())
            val w = (holder.state.value as WalletState.Unlocked).wallet
            assertEquals(srcWallet.allAddresses(), w.allAddresses())
            assertEquals((0 until accounts).map { srcWallet.accountName(it) }, (0 until accounts).map { w.accountName(it) })
            // Exported again: same version, same encrypted content.
            val again = service.serializeBackup(service.createBackup())
            assertEquals(if (accounts == 1) 1 else 2, formatVersion(again))
            assertEquals(
                Json.parseToJsonElement(json).jsonObject["encryptedContent"],
                Json.parseToJsonElement(again).jsonObject["encryptedContent"],
            )
        }
    }

    @Test
    fun `an unknown backup version is still refused`() {
        val service = WalletBackupService(tmp.root, WalletStateHolder(tmp.root))
        val bad = """{"format":"GAELIUM-WALLET-BACKUP","formatVersion":3,"exportedAt":"x","walletName":"w","encryptedContent":{"version":1,"cipher":"AES-256-GCM","kdf":"PBKDF2WithHmacSHA256","kdfIterations":600000,"salt":"aa","iv":"bb","ciphertext":"cc"}}"""
        try {
            service.parseBackup(bad)
            fail("version 3 must be refused")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("3"))
        }
        assertFalse(File(tmp.root, "wallets/default.wallet").exists())
    }
}
