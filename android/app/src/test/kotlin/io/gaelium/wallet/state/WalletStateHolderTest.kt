package io.gaelium.wallet.state

import io.gaelium.wallet.backup.WalletBackupService
import io.gaelium.wallet.state.bootstrapLegacyDev
import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.wallet.Wallet
import io.gaelium.wallet.wallet.WalletException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WalletStateHolderTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `initial state is Locked`() {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        assertEquals(WalletState.Locked, holder.state.value)
    }

    @Test
    fun `createNew persists wallet and transitions to Unlocked`() = runBlocking {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        holder.createNew("mywallet", "pass123".toCharArray())

        val state = holder.state.value
        assertTrue("State should be Unlocked", state is WalletState.Unlocked)
        val unlocked = state as WalletState.Unlocked
        assertEquals("mywallet", unlocked.logicalName)
        assertEquals("mywallet", unlocked.wallet.name)
        assertEquals(1, unlocked.wallet.keyCount)
        assertTrue(unlocked.wallet.defaultReceiveAddress.startsWith("G"))

        assertTrue("Wallet file should exist on disk", holder.hasPersisted())
    }

    @Test
    fun `unlock with correct password transitions to Unlocked`() = runBlocking {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        holder.createNew("mywallet", "correcthorse".toCharArray())

        // Lock, then re-unlock from disk.
        holder.lock()
        assertEquals(WalletState.Locked, holder.state.value)

        holder.unlock("correcthorse".toCharArray())
        val state = holder.state.value
        assertTrue("State should be Unlocked after re-unlock", state is WalletState.Unlocked)
        assertEquals("mywallet", (state as WalletState.Unlocked).logicalName)
    }

    @Test
    fun `unlock with wrong password stays Locked and throws`() = runBlocking {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        holder.createNew("mywallet", "right".toCharArray())
        holder.lock()

        assertThrows(WalletException.DecryptionFailed::class.java) {
            runBlocking { holder.unlock("wrong".toCharArray()) }
        }
        assertEquals(
            "State should remain Locked after failed unlock",
            WalletState.Locked,
            holder.state.value,
        )
    }

    @Test
    fun `lock transitions from Unlocked to Locked`() = runBlocking {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        holder.createNew("mywallet", "pw".toCharArray())
        assertTrue(holder.state.value is WalletState.Unlocked)

        holder.lock()
        assertEquals(WalletState.Locked, holder.state.value)
    }

    @Test
    @Suppress("DEPRECATION")
    fun `legacy bootstrap produces Unlocked with legacy-dev name`() {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        holder.bootstrapLegacyDev()

        val state = holder.state.value
        assertTrue("State should be Unlocked", state is WalletState.Unlocked)
        val unlocked = state as WalletState.Unlocked
        assertEquals(WalletStateHolder.LEGACY_DEV_NAME, unlocked.logicalName)
        assertEquals(1, unlocked.wallet.keyCount)
        assertTrue(unlocked.wallet.defaultReceiveAddress.startsWith("G"))

        // Legacy bootstrap must NOT write to disk.
        assertFalse(
            "Legacy bootstrap must not persist to disk",
            holder.hasPersisted(),
        )
    }

    @Test
    fun `createNew with blank name throws`() {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { holder.createNew("  ", "pw".toCharArray()) }
        }
        assertEquals(
            "State should remain Locked after failed createNew",
            WalletState.Locked,
            holder.state.value,
        )
    }

    @Test
    fun `unlock with no persisted wallet throws NotFound`() {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        assertThrows(WalletException.NotFound::class.java) {
            runBlocking { holder.unlock("anything".toCharArray()) }
        }
        assertEquals(WalletState.Locked, holder.state.value)
    }

    @Test
    fun `password is zeroized after createNew`() = runBlocking {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        val pw = "secret".toCharArray()
        holder.createNew("w", pw)
        assertTrue(
            "Password array should be zeroized after use",
            pw.all { it == '\u0000' },
        )
    }

    @Test
    fun `password is zeroized after unlock even on failure`() = runBlocking {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        val pw = "nofile".toCharArray()
        try {
            holder.unlock(pw)
        } catch (_: WalletException.NotFound) {
            // expected
        }
        assertTrue(
            "Password array should be zeroized even on failure",
            pw.all { it == '\u0000' },
        )
    }

    @Test
    fun `importFromWif persists wallet and transitions to Unlocked`() = runBlocking {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        val key = GaeliumKeyGenerator.generate()
        val address = key.address.toString()

        holder.importFromWif(
            wif = key.privateKeyWif.toCharArray(),
            name = "imported",
            password = "testpass1234".toCharArray(),
        )

        val state = holder.state.value
        assertTrue("Should be Unlocked", state is WalletState.Unlocked)
        val unlocked = state as WalletState.Unlocked
        assertEquals("imported", unlocked.logicalName)
        assertEquals(address, unlocked.wallet.defaultReceiveAddress)
        assertTrue("Wallet should be persisted", holder.hasPersisted())
    }

    @Test
    fun `importFromWif zeroes wif and password after use`() = runBlocking {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        val key = GaeliumKeyGenerator.generate()
        val wifChars = key.privateKeyWif.toCharArray()
        val pwChars = "testpass1234".toCharArray()

        holder.importFromWif(wif = wifChars, name = "imported", password = pwChars)

        assertTrue("WIF should be zeroed", wifChars.all { it == '\u0000' })
        assertTrue("Password should be zeroed", pwChars.all { it == '\u0000' })
    }

    @Test
    fun `restoreFromBackup with correct password persists and unlocks`() = runBlocking {
        val srcDir = tmp.newFolder("src")
        val src = WalletStateHolder(srcDir, Dispatchers.Unconfined)
        src.createNew("restored-name", "thepassword".toCharArray())
        val expectedAddr = (src.state.value as WalletState.Unlocked)
            .wallet.defaultReceiveAddress
        val svc = WalletBackupService(srcDir, src)
        val backup = svc.createBackup()

        val dstDir = tmp.newFolder("dst")
        val dst = WalletStateHolder(dstDir, Dispatchers.Unconfined)
        dst.restoreFromBackup(backup, "thepassword".toCharArray())

        val state = dst.state.value
        assertTrue("Should be Unlocked", state is WalletState.Unlocked)
        val unlocked = state as WalletState.Unlocked
        assertEquals("restored-name", unlocked.logicalName)
        assertEquals(expectedAddr, unlocked.wallet.defaultReceiveAddress)
        assertTrue("Wallet should be persisted", dst.hasPersisted())
    }

    @Test
    fun `restoreFromBackup with wrong password throws and rolls back`() = runBlocking {
        val srcDir = tmp.newFolder("src-rb")
        val src = WalletStateHolder(srcDir, Dispatchers.Unconfined)
        src.createNew("rb-wallet", "correctpw".toCharArray())
        val svc = WalletBackupService(srcDir, src)
        val backup = svc.createBackup()

        val dstDir = tmp.newFolder("dst-rb")
        val dst = WalletStateHolder(dstDir, Dispatchers.Unconfined)
        assertThrows(WalletException.DecryptionFailed::class.java) {
            runBlocking { dst.restoreFromBackup(backup, "wrongpw".toCharArray()) }
        }
        assertEquals(WalletState.Locked, dst.state.value)
        assertFalse("Wallet file should be deleted on rollback", dst.hasPersisted())
    }

    @Test
    fun `restoreFromBackup zeroizes password`() = runBlocking {
        val srcDir = tmp.newFolder("src-zero")
        val src = WalletStateHolder(srcDir, Dispatchers.Unconfined)
        src.createNew("zero-wallet", "pwzero".toCharArray())
        val svc = WalletBackupService(srcDir, src)
        val backup = svc.createBackup()

        val dstDir = tmp.newFolder("dst-zero")
        val dst = WalletStateHolder(dstDir, Dispatchers.Unconfined)
        val pw = "pwzero".toCharArray()
        dst.restoreFromBackup(backup, pw)

        assertTrue(
            "Password should be zeroed after restoreFromBackup",
            pw.all { it == '\u0000' },
        )
    }
}
