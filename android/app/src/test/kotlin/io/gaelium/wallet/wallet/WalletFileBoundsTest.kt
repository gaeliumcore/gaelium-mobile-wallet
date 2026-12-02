package io.gaelium.wallet.wallet

import io.gaelium.wallet.backup.WalletBackupFile
import io.gaelium.wallet.backup.WalletBackupService
import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.storage.EncryptedWalletFile
import io.gaelium.wallet.storage.WalletCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

/**
 * Opening a wallet file or a backup is bounded. At most
 * [Wallet.MAX_KEYS] keys; kdfIterations within the iOS bounds, checked
 * BEFORE any derivation (proved by the derivation counter and by time).
 * Keys are generated on the fly: no real key.
 */
class WalletFileBoundsTest {

    @get:Rule val tmp = TemporaryFolder()

    private val params = GaeliumMainNetParams.instance
    private val password = "correct horse battery"
    private val json = Json { encodeDefaults = true }

    /** An encrypted wallet holding [keyCount] freshly generated keys. */
    private fun encryptedWallet(keyCount: Int): EncryptedWalletFile {
        val snapshot = WalletSnapshot(
            version = Wallet.SCHEMA_VERSION,
            name = "bounds",
            createdAt = 1L,
            wifs = List(keyCount) { GaeliumKeyGenerator.generate(params).privateKeyWif },
            defaultReceiveIndex = 0,
            defaultChangeIndex = 0,
        )
        val plaintext = json.encodeToString(WalletSnapshot.serializer(), snapshot)
        return WalletCrypto.encrypt(listOf(plaintext), password.toCharArray())
    }

    private fun backupOf(encrypted: EncryptedWalletFile) =
        WalletBackupFile(exportedAt = "2026-11-26T00:00:00Z", walletName = "bounds", encryptedContent = encrypted)

    private fun walletFile() = File(tmp.root, "wallets/default.wallet")

    // ---- number of keys ----

    @Test
    fun `a backup of 21 keys is refused as corrupted, nothing written`() = runBlocking {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        try {
            holder.restoreFromBackup(backupOf(encryptedWallet(21)), password.toCharArray())
            fail("21 keys must be refused")
        } catch (e: WalletException.Corrupted) {
            assertTrue(e.message!!.contains("more than 20 keys"))
        }
        assertFalse("nothing written", walletFile().exists())
        assertEquals(WalletState.Locked, holder.state.value)
    }

    @Test
    fun `a backup of 20 keys is accepted`() = runBlocking {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        holder.restoreFromBackup(backupOf(encryptedWallet(20)), password.toCharArray())
        assertEquals(20, (holder.state.value as WalletState.Unlocked).wallet.keyCount)
        assertTrue(walletFile().exists())
    }

    @Test
    fun `a wallet cannot grow beyond 20 keys, so every saved wallet can be opened again`() {
        val w = Wallet.createNew("grow")
        repeat(Wallet.MAX_KEYS - 1) { w.generateAndAppendKey() }
        assertEquals(20, w.keyCount)
        try {
            w.generateAndAppendKey()
            fail("a 21st key must be refused")
        } catch (e: WalletException.AccountLimitReached) { // dedicated error (was IllegalStateException)
            assertEquals(20, e.limit)
        }
        assertEquals(20, w.keyCount)
    }

    // ---- kdfIterations ----

    private fun refusedBeforeDerivation(iterations: Int) {
        val tampered = encryptedWallet(1).copy(kdfIterations = iterations)
        val repo = WalletRepository(tmp.root)
        val before = WalletCrypto.keyDerivations.get()
        val started = System.nanoTime()
        try {
            repo.decodeVerified(tampered, password.toCharArray())
            fail("kdfIterations $iterations must be refused")
        } catch (e: WalletException.Corrupted) {
            assertTrue(e.message!!.contains("key derivation parameters"))
        }
        val ms = (System.nanoTime() - started) / 1_000_000
        assertEquals("no derivation may run for $iterations", before, WalletCrypto.keyDerivations.get())
        assertTrue("refused in $ms ms", ms < 200)
    }

    @Test
    fun `kdfIterations below the minimum is refused before any derivation`() = refusedBeforeDerivation(0)

    @Test
    fun `negative kdfIterations is refused before any derivation`() = refusedBeforeDerivation(-1)

    @Test
    fun `kdfIterations above the maximum is refused before any derivation`() =
        refusedBeforeDerivation(WalletCrypto.MAX_KDF_ITERATIONS + 1)

    @Test
    fun `a hostile file with two billion iterations never freezes the app`() {
        // Without the bound this derivation runs for tens of minutes. Run in
        // a daemon thread so that, if it ever regresses, the test fails
        // after 2 s instead of hanging the build.
        val tampered = encryptedWallet(1).copy(kdfIterations = 2_000_000_000)
        val before = WalletCrypto.keyDerivations.get()
        var outcome: Throwable? = null
        val worker = Thread {
            outcome = runCatching { WalletRepository(tmp.root).decodeVerified(tampered, password.toCharArray()) }
                .exceptionOrNull()
        }.apply { isDaemon = true; start() }
        worker.join(2_000)
        assertFalse("decryption froze on 2 000 000 000 iterations", worker.isAlive)
        assertTrue("$outcome", outcome is WalletException.Corrupted)
        assertEquals(before, WalletCrypto.keyDerivations.get())
    }

    @Test
    fun `the bounds themselves are accepted and reach the derivation`() {
        // Same bounds as iOS: [1, 10 000 000]. Tampered iterations derive a
        // different key, so the result is "wrong password", but the file was
        // NOT refused by the bound: the derivation ran.
        assertEquals(1, WalletCrypto.MIN_KDF_ITERATIONS)
        assertEquals(10_000_000, WalletCrypto.MAX_KDF_ITERATIONS)
        val repo = WalletRepository(tmp.root)
        for (iterations in listOf(WalletCrypto.MIN_KDF_ITERATIONS, WalletCrypto.MAX_KDF_ITERATIONS)) {
            val file = encryptedWallet(1).copy(kdfIterations = iterations)
            val before = WalletCrypto.keyDerivations.get()
            try {
                repo.decodeVerified(file, password.toCharArray())
                fail("tampered iterations cannot decrypt")
            } catch (_: WalletException.DecryptionFailed) {
            }
            assertEquals(before + 1, WalletCrypto.keyDerivations.get())
        }
    }

    @Test
    fun `unlocking a stored wallet with tampered kdfIterations shows Corrupted, never freezes`() = runBlocking {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        holder.createNew("stored", password.toCharArray())
        holder.lock()
        val env = WalletCrypto.fromJson(walletFile().readText())
        walletFile().writeText(WalletCrypto.toJson(env.copy(kdfIterations = 2_000_000_000)))
        val before = WalletCrypto.keyDerivations.get()
        // Daemon thread + 2 s: a regression fails the test instead of hanging the build.
        var outcome: Throwable? = null
        val worker = Thread {
            outcome = runCatching { runBlocking { holder.unlock(password.toCharArray()) } }.exceptionOrNull()
        }.apply { isDaemon = true; start() }
        worker.join(2_000)
        assertFalse("unlock froze on 2 000 000 000 iterations", worker.isAlive)
        assertTrue("$outcome", outcome is WalletException.Corrupted)
        assertEquals(before, WalletCrypto.keyDerivations.get())
        assertEquals(WalletState.Locked, holder.state.value)
    }

    // ---- size of a picked backup file ----

    @Test
    fun `a picked file above 1 MiB is not read whole`() {
        val big = ByteArray(WalletBackupService.MAX_BACKUP_BYTES + 1) { 'a'.code.toByte() }
        assertNull(WalletBackupService.readBackupText(ByteArrayInputStream(big)))
        val ok = "{\"format\":\"x\"}"
        assertEquals(ok, WalletBackupService.readBackupText(ByteArrayInputStream(ok.toByteArray())))
    }
}
