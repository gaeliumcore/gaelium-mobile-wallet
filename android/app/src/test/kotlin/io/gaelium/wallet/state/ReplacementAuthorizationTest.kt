package io.gaelium.wallet.state

import io.gaelium.wallet.backup.WalletBackupService
import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.storage.WalletCrypto
import io.gaelium.wallet.wallet.WalletException
import io.gaelium.wallet.wallet.WalletRepository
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
 * A stored wallet can only be replaced after a confirmation
 * issued by the holder itself. All keys are generated on the fly.
 */
class ReplacementAuthorizationTest {

    @get:Rule val tmp = TemporaryFolder()

    private var now = 1_000_000L

    private fun holder(dir: File = tmp.root) =
        WalletStateHolder(dir, Dispatchers.Unconfined, clock = { now })

    private fun walletFile(dir: File = tmp.root) = File(dir, "wallets/default.wallet")
    private fun previousFile(dir: File = tmp.root) = File(dir, "wallets/previous.wallet")

    /** A holder with a stored, locked wallet "old" / "old-password". */
    private fun lockedHolderWithWallet(): WalletStateHolder {
        val h = holder()
        runBlocking { h.createNew("old", "old-password".toCharArray()) }
        h.lock()
        return h
    }

    private fun assertCreateRefused(h: WalletStateHolder) {
        assertThrows(WalletException.AlreadyExists::class.java) {
            runBlocking { h.createNew("new", "new-password".toCharArray()) }
        }
    }

    // ---- 1. no confirmation, nothing replaced ----

    @Test
    fun `create, import and restore without confirmation replace nothing`() {
        val h = lockedHolderWithWallet()
        val before = walletFile().readBytes()
        val wif = GaeliumKeyGenerator.generate(GaeliumMainNetParams.instance).privateKeyWif

        val srcDir = tmp.newFolder()
        val src = WalletStateHolder(srcDir, Dispatchers.Unconfined)
        runBlocking { src.createNew("backup", "backup-password".toCharArray()) }
        val backup = WalletBackupService(srcDir, src).createBackup()

        assertCreateRefused(h)
        assertThrows(WalletException.AlreadyExists::class.java) {
            runBlocking { h.importFromWif(wif.toCharArray(), "imported", "pw-import".toCharArray()) }
        }
        assertThrows(WalletException.AlreadyExists::class.java) {
            runBlocking { h.restoreFromBackup(backup, "backup-password".toCharArray()) }
        }

        assertArrayEquals(before, walletFile().readBytes())
        assertFalse(previousFile().exists())
        assertEquals(WalletState.Locked, h.state.value)
    }

    // ---- 2. path (a) with a wrong password ----

    @Test
    fun `path a with a wrong password is refused and changes nothing`() {
        val h = lockedHolderWithWallet()
        val before = walletFile().readBytes()

        assertThrows(WalletException.DecryptionFailed::class.java) {
            runBlocking { h.authorizeReplacementWithPassword("not-the-password".toCharArray()) }
        }

        assertEquals("State unchanged", WalletState.Locked, h.state.value)
        assertCreateRefused(h)
        assertArrayEquals(before, walletFile().readBytes())
        assertFalse(previousFile().exists())
    }

    @Test
    fun `path a with the right password does not unlock the wallet`() {
        val h = lockedHolderWithWallet()
        runBlocking { h.authorizeReplacementWithPassword("old-password".toCharArray()) }
        assertEquals(WalletState.Locked, h.state.value)
    }

    @Test
    fun `path a on a corrupted file is refused with Corrupted`() {
        val h = lockedHolderWithWallet()
        walletFile().writeText("{ damaged")
        assertThrows(WalletException.Corrupted::class.java) {
            runBlocking { h.authorizeReplacementWithPassword("old-password".toCharArray()) }
        }
        assertCreateRefused(h)
        assertEquals("{ damaged", walletFile().readText())
    }

    // ---- 3. path (b): only REPLACE exactly ----

    @Test
    fun `path b refuses every variant except REPLACE exactly`() {
        val h = lockedHolderWithWallet()
        val before = walletFile().readBytes()
        for (typed in listOf("replace", "Replace", " REPLACE", "REPLACE ", "", "REPLAC", "REPLACED")) {
            assertFalse("'$typed' must be refused", h.authorizeReplacementWithConfirmationWord(typed))
            assertCreateRefused(h)
        }
        assertArrayEquals(before, walletFile().readBytes())

        assertTrue(h.authorizeReplacementWithConfirmationWord("REPLACE"))
        runBlocking { h.createNew("new", "new-password".toCharArray()) }
        assertEquals("new", (h.state.value as WalletState.Unlocked).wallet.name)
    }

    // ---- 4. after a confirmed replacement, the old wallet is kept ----

    @Test
    fun `after a confirmed replacement the previous copy decrypts with the old password`() {
        val h = lockedHolderWithWallet()
        val before = walletFile().readBytes()

        runBlocking {
            h.authorizeReplacementWithPassword("old-password".toCharArray())
            h.createNew("new", "new-password".toCharArray())
        }

        assertArrayEquals(before, previousFile().readBytes())
        val previous = WalletRepository(tmp.root).decodeVerified(
            WalletCrypto.fromJson(previousFile().readText()),
            "old-password".toCharArray(),
        )
        assertEquals("old", previous.name)
        assertTrue(h.hasPreviousWallet())
    }

    // ---- extra guards on the authorization itself ----

    @Test
    fun `an authorization is single use`() {
        val h = lockedHolderWithWallet()
        assertTrue(h.authorizeReplacementWithConfirmationWord("REPLACE"))
        runBlocking { h.createNew("second", "pw-second".toCharArray()) }
        assertThrows(WalletException.AlreadyExists::class.java) {
            runBlocking { h.createNew("third", "pw-third".toCharArray()) }
        }
    }

    @Test
    fun `an authorization expires after ten minutes`() {
        val h = lockedHolderWithWallet()
        assertTrue(h.authorizeReplacementWithConfirmationWord("REPLACE"))
        now += WalletStateHolder.REPLACEMENT_VALIDITY_MS + 1
        assertCreateRefused(h)
    }

    @Test
    fun `an authorization only covers the wallet that was confirmed`() {
        val h = lockedHolderWithWallet()
        assertTrue(h.authorizeReplacementWithConfirmationWord("REPLACE"))
        // The stored wallet changes after the confirmation (other instance).
        WalletRepository(tmp.root).replace(
            io.gaelium.wallet.wallet.Wallet.createNew("other"),
            "pw-other".toCharArray(),
        )
        assertCreateRefused(h)
    }

    @Test
    fun `clearing the authorization cancels it`() {
        val h = lockedHolderWithWallet()
        assertTrue(h.authorizeReplacementWithConfirmationWord("REPLACE"))
        h.clearReplacementAuthorization()
        assertCreateRefused(h)
    }

    @Test
    fun `no confirmation is needed when no wallet is stored`() {
        val h = holder()
        runBlocking { h.createNew("first", "pw-first".toCharArray()) }
        assertTrue(h.hasPersisted())
        assertFalse("Nothing was replaced, so no previous copy", previousFile().exists())
    }

    @Test
    fun `path b is refused when there is no wallet to replace`() {
        assertFalse(holder().authorizeReplacementWithConfirmationWord("REPLACE"))
    }
}
