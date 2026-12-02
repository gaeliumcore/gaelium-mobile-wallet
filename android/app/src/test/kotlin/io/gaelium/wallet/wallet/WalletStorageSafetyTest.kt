package io.gaelium.wallet.wallet

import io.gaelium.wallet.backup.WalletBackupFile
import io.gaelium.wallet.backup.WalletBackupService
import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.storage.WalletCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Storage safety rules. Every key used here is generated on the
 * fly and never holds funds.
 */
class WalletStorageSafetyTest {

    @get:Rule val tmp = TemporaryFolder()

    private class SimulatedCrash : RuntimeException("simulated crash")

    /** Throws (simulated crash) the [occurrence]-th time [step] is reached. */
    private class CrashAt(private val step: StorageFaults.Step, private val occurrence: Int = 1) : StorageFaults {
        private var seen = 0
        override fun at(step: StorageFaults.Step) {
            if (step == this.step && ++seen == occurrence) throw SimulatedCrash()
        }
    }

    private fun walletFile(dir: File) = File(dir, "wallets/default.wallet")
    private fun previousFile(dir: File) = File(dir, "wallets/previous.wallet")

    private fun holder(dir: File) = WalletStateHolder(dir, Dispatchers.Unconfined)

    /** Persists a wallet named [name] with [password] in [dir]; returns its file bytes. */
    private fun storeWallet(dir: File, name: String, password: String): ByteArray {
        WalletRepository(dir).save(Wallet.createNew(name), password.toCharArray())
        return walletFile(dir).readBytes()
    }

    private fun backupOf(name: String, password: String): WalletBackupFile {
        val dir = tmp.newFolder()
        val src = holder(dir)
        runBlocking { src.createNew(name, password.toCharArray()) }
        return WalletBackupService(dir, src).createBackup()
    }

    // ---- 1. crash in the middle of a write ----

    @Test
    fun `crash in the middle of writing the new wallet leaves the old one intact`() {
        val dir = tmp.root
        val before = storeWallet(dir, "old", "old-password")

        // replace() writes previous.wallet first, then default.wallet:
        // occurrence 2 of PARTIAL_WRITE is half-way through default.wallet.
        val faulty = WalletRepository(dir, CrashAt(StorageFaults.Step.PARTIAL_WRITE, occurrence = 2))
        assertThrows(SimulatedCrash::class.java) {
            faulty.replace(Wallet.createNew("new"), "new-password".toCharArray())
        }

        assertArrayEquals("Old wallet must be byte-identical", before, walletFile(dir).readBytes())
        val reloaded = WalletRepository(dir).load("old-password".toCharArray())
        assertEquals("old", reloaded.name)
        assertTrue("A half-written temp file is left behind and ignored", File(dir, "wallets/default.wallet.tmp").exists())
    }

    @Test
    fun `crash just before the rename leaves the old wallet intact`() {
        val dir = tmp.root
        val before = storeWallet(dir, "old", "old-password")

        val faulty = WalletRepository(dir, CrashAt(StorageFaults.Step.BEFORE_RENAME, occurrence = 2))
        assertThrows(SimulatedCrash::class.java) {
            faulty.replace(Wallet.createNew("new"), "new-password".toCharArray())
        }

        assertArrayEquals(before, walletFile(dir).readBytes())
        assertEquals("old", WalletRepository(dir).load("old-password".toCharArray()).name)
    }

    @Test
    fun `crash after the previous copy but before the switch keeps the old wallet current`() {
        val dir = tmp.root
        val before = storeWallet(dir, "old", "old-password")

        val faulty = WalletRepository(dir, CrashAt(StorageFaults.Step.PREVIOUS_SAVED))
        assertThrows(SimulatedCrash::class.java) {
            faulty.replace(Wallet.createNew("new"), "new-password".toCharArray())
        }

        assertArrayEquals(before, walletFile(dir).readBytes())
        assertArrayEquals(before, previousFile(dir).readBytes())
        assertEquals("old", WalletRepository(dir).load("old-password".toCharArray()).name)
    }

    @Test
    fun `crash while writing a first wallet leaves no wallet and no empty file`() {
        val dir = tmp.root
        val faulty = WalletRepository(dir, CrashAt(StorageFaults.Step.PARTIAL_WRITE))
        assertThrows(SimulatedCrash::class.java) {
            faulty.save(Wallet.createNew("first"), "pw-first".toCharArray())
        }
        assertFalse("No (empty or truncated) wallet file", walletFile(dir).exists())
        assertFalse(WalletRepository(dir).exists())
    }

    // ---- 2. failed restores never touch the stored wallet ----

    private fun assertRestoreFailsWithoutChange(
        backup: WalletBackupFile,
        password: String,
        expected: Class<out Throwable>,
    ) {
        val dir = tmp.newFolder()
        val dst = holder(dir)
        runBlocking { dst.createNew("existing", "existing-password".toCharArray()) }
        val before = walletFile(dir).readBytes()

        // Worst case: the replacement was confirmed (replacement authorization), so
        // only the failing backup can prevent the write.
        assertTrue(dst.authorizeReplacementWithConfirmationWord("REPLACE"))
        assertThrows(expected) {
            runBlocking { dst.restoreFromBackup(backup, password.toCharArray()) }
        }

        assertArrayEquals("Stored wallet must be byte-identical", before, walletFile(dir).readBytes())
        assertFalse("Nothing replaced, so no previous copy", previousFile(dir).exists())
        assertEquals("existing", WalletRepository(dir).load("existing-password".toCharArray()).name)
    }

    @Test
    fun `restore with a wrong password leaves the stored wallet byte-identical`() {
        assertRestoreFailsWithoutChange(
            backupOf("backup", "backup-password"),
            "not-the-password",
            WalletException.DecryptionFailed::class.java,
        )
    }

    @Test
    fun `restore of a corrupted backup leaves the stored wallet byte-identical`() {
        val good = backupOf("backup", "backup-password")
        val corrupted = good.copy(
            encryptedContent = good.encryptedContent.copy(ciphertext = "%%% not base64 %%%"),
        )
        assertRestoreFailsWithoutChange(corrupted, "backup-password", WalletException.Corrupted::class.java)
    }

    @Test
    fun `restore of a truncated backup leaves the stored wallet byte-identical`() {
        val good = backupOf("backup", "backup-password")
        val ct = good.encryptedContent.ciphertext
        val truncated = good.copy(
            encryptedContent = good.encryptedContent.copy(ciphertext = ct.substring(0, (ct.length / 2) / 4 * 4)),
        )
        // A truncated ciphertext fails the AES-GCM authentication.
        assertRestoreFailsWithoutChange(truncated, "backup-password", WalletException.DecryptionFailed::class.java)
    }

    @Test
    fun `a truncated backup file is rejected before the stored wallet is involved`() {
        val dir = tmp.newFolder()
        val dst = holder(dir)
        runBlocking { dst.createNew("existing", "existing-password".toCharArray()) }
        val before = walletFile(dir).readBytes()
        val service = WalletBackupService(dir, dst)
        val json = service.serializeBackup(backupOf("backup", "backup-password"))

        assertThrows(IllegalArgumentException::class.java) {
            service.parseBackup(json.substring(0, json.length / 2))
        }
        assertArrayEquals(before, walletFile(dir).readBytes())
    }

    // ---- 3. ordinary writes never replace ----

    @Test
    fun `ordinary writes on an existing wallet are refused and change nothing`() {
        val dir = tmp.root
        val h = holder(dir)
        runBlocking { h.createNew("existing", "existing-password".toCharArray()) }
        val before = walletFile(dir).readBytes()
        val wif = GaeliumKeyGenerator.generate(GaeliumMainNetParams.instance).privateKeyWif

        assertThrows(WalletException.AlreadyExists::class.java) {
            WalletRepository(dir).save(Wallet.createNew("other"), "pw-other".toCharArray())
        }
        assertThrows(WalletException.AlreadyExists::class.java) {
            runBlocking { h.createNew("other", "pw-other".toCharArray()) }
        }
        assertThrows(WalletException.AlreadyExists::class.java) {
            runBlocking { h.importFromWif(wif.toCharArray(), "imported", "pw-import".toCharArray()) }
        }
        assertThrows(WalletException.AlreadyExists::class.java) {
            runBlocking { h.restoreFromBackup(backupOf("b", "pw-backup"), "pw-backup".toCharArray()) }
        }

        assertArrayEquals(before, walletFile(dir).readBytes())
        assertFalse(previousFile(dir).exists())
    }

    // ---- 4. explicit replacement keeps the previous wallet ----

    @Test
    fun `explicit replacement keeps the previous wallet decryptable with its old password`() {
        val dir = tmp.root
        val before = storeWallet(dir, "old", "old-password")

        WalletRepository(dir).replace(Wallet.createNew("new"), "new-password".toCharArray())

        val repo = WalletRepository(dir)
        assertTrue(repo.hasPreviousWallet())
        assertArrayEquals("Previous copy is the old file as is", before, previousFile(dir).readBytes())
        val previous = repo.decodeVerified(
            WalletCrypto.fromJson(previousFile(dir).readText()),
            "old-password".toCharArray(),
        )
        assertEquals("old", previous.name)
        assertEquals("new", repo.load("new-password".toCharArray()).name)
    }

    @Test
    fun `screen paths replace explicitly and keep the previous wallet`() {
        val dir = tmp.root
        val h = holder(dir)
        runBlocking { h.createNew("old", "old-password".toCharArray()) }
        val before = walletFile(dir).readBytes()

        runBlocking {
            h.authorizeReplacementWithPassword("old-password".toCharArray())
            h.createNew("new", "new-password".toCharArray())
        }

        assertArrayEquals(before, previousFile(dir).readBytes())
        assertTrue(h.hasPreviousWallet())
    }

    // ---- 5. swap with the previous wallet, and back ----

    @Test
    fun `swapping with the previous wallet and back restores both intact`() {
        val dir = tmp.root
        val oldBytes = storeWallet(dir, "old", "old-password")
        WalletRepository(dir).replace(Wallet.createNew("new"), "new-password".toCharArray())
        val newBytes = walletFile(dir).readBytes()

        WalletRepository(dir).swapWithPrevious()
        assertArrayEquals(oldBytes, walletFile(dir).readBytes())
        assertArrayEquals(newBytes, previousFile(dir).readBytes())
        assertEquals("old", WalletRepository(dir).load("old-password".toCharArray()).name)

        WalletRepository(dir).swapWithPrevious()
        assertArrayEquals(newBytes, walletFile(dir).readBytes())
        assertArrayEquals(oldBytes, previousFile(dir).readBytes())
        assertEquals("new", WalletRepository(dir).load("new-password".toCharArray()).name)
    }

    @Test
    fun `holder swap locks the wallet and needs the other password`() {
        val dir = tmp.root
        val h = holder(dir)
        runBlocking { h.createNew("old", "old-password".toCharArray()) }
        runBlocking {
            h.authorizeReplacementWithPassword("old-password".toCharArray())
            h.createNew("new", "new-password".toCharArray())
        }

        runBlocking { h.swapWithPreviousWallet() }

        assertEquals(WalletState.Locked, h.state.value)
        assertThrows(WalletException.DecryptionFailed::class.java) {
            runBlocking { h.unlock("new-password".toCharArray()) }
        }
        runBlocking { h.unlock("old-password".toCharArray()) }
        assertEquals("old", (h.state.value as WalletState.Unlocked).wallet.name)
    }

    @Test
    fun `swap without a previous wallet is refused`() {
        val dir = tmp.root
        storeWallet(dir, "only", "pw-only")
        assertThrows(WalletException.NoPreviousWallet::class.java) {
            WalletRepository(dir).swapWithPrevious()
        }
    }

    @Test
    fun `a swap interrupted at any step is recovered with both wallets intact`() {
        for (step in listOf(
            StorageFaults.Step.SWAP_PENDING_WRITTEN,
            StorageFaults.Step.SWAP_CURRENT_WRITTEN,
        )) {
            val dir = tmp.newFolder()
            val oldBytes = storeWallet(dir, "old", "old-password")
            WalletRepository(dir).replace(Wallet.createNew("new"), "new-password".toCharArray())
            val newBytes = walletFile(dir).readBytes()

            assertThrows(SimulatedCrash::class.java) {
                WalletRepository(dir, CrashAt(step)).swapWithPrevious()
            }

            // Next start: recovery runs in the constructor.
            val repo = WalletRepository(dir)
            val current = walletFile(dir).readBytes()
            val previous = previousFile(dir).readBytes()
            val pair = setOf(current.toList(), previous.toList())
            assertEquals("$step: both wallets kept", setOf(oldBytes.toList(), newBytes.toList()), pair)
            assertFalse("$step: swap.pending resolved", File(dir, "wallets/swap.pending").exists())
            assertTrue(repo.exists() && repo.hasPreviousWallet())
        }
    }

    // ---- 6. corrupted file vs wrong password ----

    @Test
    fun `a corrupted wallet file is reported as Corrupted and is never written`() {
        val dir = tmp.root
        storeWallet(dir, "w", "pw-good")
        val garbage = "{ this is not a wallet".toByteArray()
        walletFile(dir).writeBytes(garbage)

        assertThrows(WalletException.Corrupted::class.java) {
            WalletRepository(dir).load("pw-good".toCharArray())
        }
        val h = holder(dir)
        assertThrows(WalletException.Corrupted::class.java) {
            runBlocking { h.unlock("pw-good".toCharArray()) }
        }
        assertFalse(h.state.value is WalletState.Unlocked)
        assertArrayEquals("Corrupted file left as is", garbage, walletFile(dir).readBytes())
        assertTrue("Still seen as present (not silently replaced)", h.hasPersisted())
    }

    @Test
    fun `a structurally damaged envelope is Corrupted, a wrong password is DecryptionFailed`() {
        val dir = tmp.root
        val good = storeWallet(dir, "w", "pw-good")

        assertThrows(WalletException.DecryptionFailed::class.java) {
            WalletRepository(dir).load("pw-bad".toCharArray())
        }
        assertArrayEquals(good, walletFile(dir).readBytes())

        val env = WalletCrypto.fromJson(String(good))
        val damaged = WalletCrypto.toJson(env.copy(iv = "@@@@")).toByteArray()
        walletFile(dir).writeBytes(damaged)
        assertThrows(WalletException.Corrupted::class.java) {
            WalletRepository(dir).load("pw-good".toCharArray())
        }
        assertArrayEquals(damaged, walletFile(dir).readBytes())
    }
}
