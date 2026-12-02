package io.gaelium.wallet.security.biometric

import io.gaelium.wallet.backup.WalletBackupService
import io.gaelium.wallet.state.ActiveAccountStore
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.ui.settings.BiometricEnableFlow
import io.gaelium.wallet.ui.settings.BiometricRow
import io.gaelium.wallet.ui.settings.BiometricSettingsViewModel
import io.gaelium.wallet.ui.settings.biometricRow
import io.gaelium.wallet.ui.showkey.QrBitmapEncoder
import io.gaelium.wallet.ui.showkey.ShowPrivateKeyUiState
import io.gaelium.wallet.ui.showkey.ShowPrivateKeyViewModel
import io.gaelium.wallet.ui.unlock.UnlockUiState
import io.gaelium.wallet.ui.unlock.UnlockViewModel
import io.gaelium.wallet.wallet.WalletException
import io.gaelium.wallet.wallet.WalletRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Biometric unlock. The Keystore and BiometricPrompt are replaced
 * by fakes (a software AES-GCM key that can be "invalidated", a scripted
 * prompt); the logic around them is the production code. Throwaway wallets,
 * no real key, nothing leaves the machine.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BiometricUnlockTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val password = "biometric wallet pw"

    @Before
    fun setup() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** Software stand-in for the Keystore key; [invalidate] = a fingerprint added. */
    private class FakeKeyStore : BiometricKeyStore {
        var key: SecretKey? = null
        var invalidated = false
        var created = 0
        override fun newEncryptCipher(): Cipher {
            invalidated = false
            created++
            key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        }
        override fun decryptCipher(iv: ByteArray): Cipher {
            val k = key ?: throw BiometricKeyInvalidated()
            if (invalidated) throw BiometricKeyInvalidated()
            return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, iv)) }
        }
        override fun hasKey() = key != null
        override fun deleteKey() { key = null }
        fun invalidate() { invalidated = true }
    }

    /** Scripted prompt: by default it authenticates the Cipher it is given. */
    private class FakePrompt : BiometricAuthenticator {
        var calls = 0
        val texts = mutableListOf<BiometricPromptText>()
        var answer: (Cipher) -> BiometricAuthResult = { BiometricAuthResult.Success(it) }
        override suspend fun authenticate(cipher: Cipher, text: BiometricPromptText): BiometricAuthResult {
            calls++
            texts += text
            return answer(cipher)
        }
    }

    private var strong = true

    /** A fingerprint enrolled on the phone (false = all removed, hardware still there). */
    private var enrolled = true
    private val keyStore = FakeKeyStore()
    private val prompt = FakePrompt()
    private lateinit var holder: WalletStateHolder
    private lateinit var biometric: BiometricUnlock
    private val secretFile get() = BiometricSecretFile(tmp.root)

    /** The production wiring: the holder turns biometrics off on every replacement. */
    private fun wire(hook: Boolean = true) {
        lateinit var b: BiometricUnlock
        holder = WalletStateHolder(
            tmp.root, dispatcher, activeAccountStore = ActiveAccountStore.InMemory(),
            onStoredWalletReplaced = if (hook) ({ b.disableBecause(BiometricOffReason.WALLET_REPLACED) }) else ({}),
        )
        val capability = object : BiometricCapability {
            override fun strongBiometricsAvailable() = strong && enrolled
            override fun needsEnrollment() = strong && !enrolled
        }
        b = BiometricUnlock(capability, keyStore, secretFile) { holder.verifyPassword(it) }
        biometric = b
    }

    private fun newWalletLocked(accounts: Int = 1) = runBlocking {
        holder.createNew("Main", password.toCharArray())
        repeat(accounts - 1) { holder.addAccount(password.toCharArray()) }
        holder.lock()
    }

    private fun enable() = runBlocking {
        assertEquals(EnableResult.Enabled, biometric.enable(password.toCharArray(), prompt))
        assertTrue(biometric.state.value.enabled)
    }

    private fun unlocked() = holder.state.value as WalletState.Unlocked

    // ==== 1. option visibility, activation needs the wallet password ====

    @Test
    fun `without a strong biometric the option is not offered and cannot be turned on`() = runBlocking {
        strong = false
        wire()
        newWalletLocked()
        biometric.refresh()
        assertFalse(biometric.state.value.available)
        val settings = BiometricSettingsViewModel(biometric)
        settings.startEnable()
        assertEquals(BiometricEnableFlow.None, settings.flow.value)
        assertEquals(EnableResult.NotAvailable, biometric.enable(password.toCharArray(), prompt))
        assertEquals(0, prompt.calls)
        assertFalse(secretFile.exists())
    }

    @Test
    fun `the option is off by default and a wrong wallet password turns nothing on`() = runBlocking {
        wire()
        newWalletLocked()
        assertTrue(biometric.state.value.available)
        assertFalse("off by default", biometric.state.value.enabled)
        val settings = BiometricSettingsViewModel(biometric)
        settings.startEnable()
        assertEquals(BiometricEnableFlow.AskPassword(), settings.flow.value)
        settings.confirmEnable("not the password".toCharArray(), prompt)
        assertEquals(BiometricEnableFlow.AskPassword("Wrong password"), settings.flow.value)
        assertEquals("no prompt before the password is right", 0, prompt.calls)
        assertEquals(0, keyStore.created)
        assertFalse(secretFile.exists())
        assertFalse(biometric.state.value.enabled)

        settings.confirmEnable(password.toCharArray(), prompt)
        assertEquals(BiometricEnableFlow.None, settings.flow.value)
        assertTrue(biometric.state.value.enabled)
        assertEquals(BiometricUnlock.ENABLE_PROMPT, prompt.texts.single())
        assertEquals("Biometric unlock is on.", settings.message.value)

        settings.disable() // turning it off asks for nothing
        assertFalse(biometric.state.value.enabled)
        assertFalse(secretFile.exists())
        assertFalse(keyStore.hasKey())
    }

    @Test
    fun `a cancelled prompt while turning on stores nothing`() = runBlocking {
        wire()
        newWalletLocked()
        prompt.answer = { BiometricAuthResult.Cancelled }
        assertEquals(EnableResult.NotAuthenticated(BiometricAuthResult.Cancelled), biometric.enable(password.toCharArray(), prompt))
        assertFalse(secretFile.exists())
        assertFalse(keyStore.hasKey())
    }

    // ==== 2. same final state as the password, password wiped ====

    @Test
    fun `biometric unlock gives exactly the state of a password unlock`() {
        wire()
        newWalletLocked(accounts = 3)
        enable()
        holder.selectAccountAfterUnlock(2)

        val byPassword = UnlockViewModel(holder, biometric)
        byPassword.unlock(password.toCharArray())
        assertEquals(UnlockUiState.Success, byPassword.uiState.value)
        val a = unlocked()
        val expected = listOf(a.logicalName, a.activeAccount, a.wallet.allAddresses(), (0 until 3).map { a.wallet.accountName(it) })
        holder.lock()

        val byBiometrics = UnlockViewModel(holder, biometric)
        assertTrue(byBiometrics.canUseBiometrics())
        byBiometrics.unlockWithBiometrics(prompt)
        assertEquals(UnlockUiState.Success, byBiometrics.uiState.value)
        val b = unlocked()
        assertEquals(expected, listOf(b.logicalName, b.activeAccount, b.wallet.allAddresses(), (0 until 3).map { b.wallet.accountName(it) }))
        assertEquals(BiometricUnlock.UNLOCK_PROMPT, prompt.texts.last())
    }

    @Test
    fun `the decrypted password is wiped right after use and kept nowhere`() = runBlocking {
        wire()
        newWalletLocked()
        enable()
        var seen: CharArray? = null
        var whileUsed = ""
        val outcome = biometric.unlock(prompt) { pw ->
            seen = pw
            whileUsed = String(pw)
            holder.unlock(pw.copyOf())
        }
        assertEquals(BiometricUnlockOutcome.PasswordUsed, outcome)
        assertEquals(password, whileUsed)
        assertTrue("wiped after use", seen!!.all { it == '\u0000' })
        // No field of the biometric logic can hold a password or its bytes.
        val holders = BiometricUnlock::class.java.declaredFields.filter {
            it.type == CharArray::class.java || it.type == ByteArray::class.java || it.type == String::class.java
        }
        assertEquals(emptyList<java.lang.reflect.Field>(), holders)
    }

    @Test
    fun `only the Cipher the prompt authenticated can decrypt`() = runBlocking {
        wire()
        newWalletLocked()
        enable()
        prompt.answer = { BiometricAuthResult.Success(Cipher.getInstance("AES/GCM/NoPadding")) }
        var used = false
        val outcome = biometric.unlock(prompt) { used = true }
        assertEquals(BiometricUnlockOutcome.NotAuthenticated(BiometricAuthResult.Error(BiometricUnlock.ERROR_FOREIGN_CIPHER)), outcome)
        assertFalse(used)
        assertTrue(holder.state.value is WalletState.Locked)
    }

    @Test
    fun `a cancelled prompt or a lockout leaves the password field, and the password still works`() {
        wire()
        newWalletLocked()
        enable()
        val vm = UnlockViewModel(holder, biometric)
        prompt.answer = { BiometricAuthResult.UsePassword }
        vm.unlockWithBiometrics(prompt)
        assertEquals(UnlockUiState.Idle, vm.uiState.value)
        prompt.answer = { BiometricAuthResult.Lockout(permanent = false) }
        vm.unlockWithBiometrics(prompt)
        assertEquals(UnlockUiState.Error("Too many attempts. Unlock with your password."), vm.uiState.value)
        assertTrue(holder.state.value is WalletState.Locked)
        assertTrue("a lockout does not turn the option off", biometric.state.value.enabled)
        vm.unlock(password.toCharArray())
        assertEquals(UnlockUiState.Success, vm.uiState.value)
    }

    // ==== 3. invalidation ====

    @Test
    fun `a new fingerprint turns the option off, deletes key and secret, says so, and the password works`() {
        wire()
        newWalletLocked()
        enable()
        keyStore.invalidate()
        val vm = UnlockViewModel(holder, biometric)
        vm.unlockWithBiometrics(prompt)
        assertEquals(UnlockUiState.Idle, vm.uiState.value)
        assertTrue(holder.state.value is WalletState.Locked)
        assertFalse(biometric.state.value.enabled)
        assertFalse(keyStore.hasKey())
        assertFalse(secretFile.exists())
        assertEquals(BiometricUnlock.noticeFor(BiometricOffReason.KEY_INVALIDATED), biometric.state.value.notice)
        assertEquals("only the enable prompt was shown", 1, prompt.calls)
        vm.unlock(password.toCharArray())
        assertEquals(UnlockUiState.Success, vm.uiState.value)
    }

    @Test
    fun `any decryption error turns the option off too`() {
        wire()
        newWalletLocked()
        enable()
        val (iv, ct) = secretFile.load()!!
        ct[0] = (ct[0].toInt() xor 1).toByte()
        secretFile.save(iv, ct) // the GCM tag no longer matches
        val vm = UnlockViewModel(holder, biometric)
        vm.unlockWithBiometrics(prompt)
        assertTrue(holder.state.value is WalletState.Locked)
        assertFalse(biometric.state.value.enabled)
        assertFalse(secretFile.exists())
        assertEquals(BiometricUnlock.noticeFor(BiometricOffReason.DECRYPTION_FAILED), biometric.state.value.notice)
    }

    @Test
    fun `a stored password that no longer opens the wallet turns the option off`() = runBlocking {
        wire(hook = false) // as if the wallet changed without the hook
        newWalletLocked()
        enable()
        holder.authorizeReplacementWithConfirmationWord(WalletStateHolder.REPLACEMENT_CONFIRMATION_WORD)
        holder.createNew("Other", "another password".toCharArray())
        holder.lock()
        val vm = UnlockViewModel(holder, biometric)
        vm.unlockWithBiometrics(prompt)
        assertEquals(UnlockUiState.Idle, vm.uiState.value)
        assertTrue(holder.state.value is WalletState.Locked)
        assertFalse(biometric.state.value.enabled)
        assertEquals(BiometricUnlock.noticeFor(BiometricOffReason.PASSWORD_OUTDATED), biometric.state.value.notice)
    }

    // ==== 4. replacement, restore, restore previous: off every time ====

    @Test
    fun `replacing the wallet after confirmation turns biometric unlock off`() = runBlocking {
        wire()
        newWalletLocked()
        enable()
        holder.authorizeReplacementWithPassword(password.toCharArray())
        holder.createNew("New", "new password 1".toCharArray())
        assertFalse(biometric.state.value.enabled)
        assertFalse(keyStore.hasKey())
        assertFalse(secretFile.exists())
        assertEquals(BiometricUnlock.noticeFor(BiometricOffReason.WALLET_REPLACED), biometric.state.value.notice)
    }

    @Test
    fun `restoring a backup turns biometric unlock off`() = runBlocking {
        wire()
        holder.createNew("Main", password.toCharArray())
        val backup = WalletBackupService(tmp.root, holder).createBackup()
        holder.lock()
        enable()
        holder.authorizeReplacementWithPassword(password.toCharArray())
        holder.restoreFromBackup(backup, password.toCharArray())
        assertFalse(biometric.state.value.enabled)
        assertFalse(secretFile.exists())
    }

    @Test
    fun `restore previous wallet turns biometric unlock off`() = runBlocking {
        wire()
        newWalletLocked()
        holder.authorizeReplacementWithPassword(password.toCharArray())
        holder.createNew("Second", password.toCharArray()) // keeps the first as previous
        holder.lock()
        enable()
        assertTrue(holder.hasPreviousWallet())
        holder.swapWithPreviousWallet()
        assertFalse(biometric.state.value.enabled)
        assertFalse(keyStore.hasKey())
        assertFalse(secretFile.exists())
    }

    // ==== 5. sensitive actions still need the password after a biometric unlock ====

    @Test
    fun `after a biometric unlock every sensitive action still needs the typed password`() = runBlocking {
        wire()
        newWalletLocked(accounts = 2)
        enable()
        UnlockViewModel(holder, biometric).unlockWithBiometrics(prompt)
        assertTrue(holder.state.value is WalletState.Unlocked)
        val promptsSoFar = prompt.calls
        val file = File(File(tmp.root, WalletRepository.WALLET_DIR), WalletRepository.DEFAULT_WALLET_FILENAME)
        val before = file.readBytes()

        val show = ShowPrivateKeyViewModel(holder, QrBitmapEncoder { null })
        show.verifyAndReveal(CharArray(0))
        assertEquals(ShowPrivateKeyUiState.AuthError("Wrong password"), show.uiState.value)
        show.verifyAndReveal("wrong".toCharArray())
        assertEquals(ShowPrivateKeyUiState.AuthError("Wrong password"), show.uiState.value)

        for (action in listOf<suspend () -> Unit>(
            { holder.addAccount("wrong".toCharArray()) },
            { holder.addAccountFromWif(io.gaelium.wallet.keys.GaeliumKeyGenerator.generate().privateKeyWif.toCharArray(), "wrong".toCharArray()) },
            { holder.renameAccount(1, "X", "wrong".toCharArray()) },
            { holder.deleteAccount(1, "wrong".toCharArray()) },
            { holder.authorizeReplacementWithPassword("wrong".toCharArray()) },
        )) {
            try {
                action()
                fail("a sensitive action went through without the password")
            } catch (_: WalletException.DecryptionFailed) {
            }
        }
        try {
            holder.createNew("Other", "another password".toCharArray())
            fail("a replacement went through")
        } catch (_: WalletException.AlreadyExists) {
        }
        assertEquals("the file is unchanged", before.toList(), file.readBytes().toList())
        assertEquals("no action used biometrics", promptsSoFar, prompt.calls)
        assertEquals(2, unlocked().wallet.accountCount)

        show.verifyAndReveal(password.toCharArray()) // the typed password still works
        assertTrue(show.uiState.value is ShowPrivateKeyUiState.Revealed)
    }

    // ==== 6. the secret is not in the folder moved between phones ====

    @Test
    fun `the encrypted password is outside wallets, the only folder of a phone transfer`() {
        wire()
        newWalletLocked()
        enable()
        val walletsDir = File(tmp.root, WalletRepository.WALLET_DIR).canonicalFile
        val secret = secretFile.path.canonicalFile
        assertTrue(secret.isFile)
        assertFalse(secret.path.startsWith(walletsDir.path + File.separator))
        assertEquals(File(tmp.root, "biometric").canonicalPath, secret.parentFile!!.path)
        assertTrue(walletsDir.walkTopDown().none { it.name == BiometricSecretFile.FILE_NAME })

        val rules = File("src/main/res/xml/data_extraction_rules.xml").readText()
        val transfer = rules.substringAfter("<device-transfer>").substringBefore("</device-transfer>")
        val includes = Regex("<include[^>]*/>").findAll(transfer).map { it.value }.toList()
        assertEquals(listOf("<include domain=\"file\" path=\"wallets/\" />"), includes)
        assertFalse(rules.substringAfter("<cloud-backup>").substringBefore("</cloud-backup>").contains("<include"))
    }

    // ==== 7. Fingerprint removed, the option is OFF for good ====

    /** What every screen reads, plus what is stored. */
    private data class Seen(
        val enabled: Boolean,
        val available: Boolean,
        val needsEnrollment: Boolean,
        val notice: String?,
        val row: BiometricRow,
        val key: Boolean,
        val secret: Boolean,
    )

    private fun seen() = biometric.state.value.let {
        Seen(it.enabled, it.available, it.needsEnrollment, it.notice, biometricRow(it), keyStore.hasKey(), secretFile.exists())
    }

    /** The only fingerprint removed in the phone settings: none enrolled, key invalidated. */
    private fun removeOnlyFingerprint() {
        enrolled = false
        keyStore.invalidate()
    }

    private val offForGood = Seen(
        enabled = false,
        available = false,
        needsEnrollment = true,
        notice = BiometricUnlock.noticeFor(BiometricOffReason.KEY_INVALIDATED),
        row = BiometricRow.GREYED,
        key = false,
        secret = false,
    )

    @Test
    fun `removing the only fingerprint turns the option off for good, key and secret erased, switch Off and greyed`() {
        wire()
        newWalletLocked()
        enable()
        removeOnlyFingerprint()
        BiometricSettingsViewModel(biometric).refresh() // Settings opened
        assertEquals(offForGood, seen())
        assertFalse("the switch shows Off", biometric.state.value.enabled)
    }

    @Test
    fun `no fingerprint enrolled turns it off even if the key still opens`() {
        // A phone that does not invalidate the key when the last fingerprint goes.
        wire()
        newWalletLocked()
        enable()
        enrolled = false
        biometric.refresh()
        assertEquals(offForGood, seen())
    }

    @Test
    fun `a key that went missing while the secret stayed turns the option off`() {
        wire()
        newWalletLocked()
        enable()
        keyStore.deleteKey()
        biometric.refresh()
        assertFalse(biometric.state.value.enabled)
        assertFalse(secretFile.exists())
        assertEquals(BiometricUnlock.noticeFor(BiometricOffReason.KEY_INVALIDATED), biometric.state.value.notice)
    }

    @Test
    fun `a fingerprint added later leaves the option Off, and turning it on asks the wallet password again`() = runBlocking {
        wire()
        newWalletLocked()
        enable()
        removeOnlyFingerprint()
        val vm = BiometricSettingsViewModel(biometric)
        assertEquals(offForGood, seen())

        enrolled = true // a new fingerprint, back from the phone settings
        vm.refresh()
        assertTrue(biometric.state.value.available)
        assertFalse("never turned back on by itself", biometric.state.value.enabled)
        assertEquals(BiometricRow.ACTIVE, biometricRow(biometric.state.value))
        assertFalse(keyStore.hasKey())
        assertFalse(secretFile.exists())
        assertEquals("no prompt since the first enable", 1, prompt.calls)
        assertEquals(1, keyStore.created)

        vm.startEnable()
        assertEquals(BiometricEnableFlow.AskPassword(), vm.flow.value)
        vm.confirmEnable("not the password".toCharArray(), prompt)
        assertEquals(BiometricEnableFlow.AskPassword(BiometricSettingsViewModel.WRONG_PASSWORD_MESSAGE), vm.flow.value)
        assertFalse(biometric.state.value.enabled)
        assertEquals(1, keyStore.created)

        vm.confirmEnable(password.toCharArray(), prompt)
        assertEquals(BiometricEnableFlow.None, vm.flow.value)
        assertTrue(biometric.state.value.enabled)
        assertEquals(2, keyStore.created)
        assertEquals(2, prompt.calls)

        val unlock = UnlockViewModel(holder, biometric)
        unlock.unlockWithBiometrics(prompt)
        assertEquals(UnlockUiState.Success, unlock.uiState.value)
    }

    @Test
    fun `an invalidated key found at the unlock screen falls back to the password, without a raw error`() {
        wire()
        newWalletLocked()
        enable()
        keyStore.invalidate() // fingerprints changed, one still enrolled
        val vm = UnlockViewModel(holder, biometric)
        assertFalse("no prompt offered", vm.canUseBiometrics())
        vm.unlockWithBiometrics(prompt) // the button, had it been shown
        assertEquals("only the enable prompt was shown", 1, prompt.calls)
        assertEquals(UnlockUiState.Idle, vm.uiState.value)
        val s = biometric.state.value
        assertFalse(s.enabled)
        assertFalse(keyStore.hasKey())
        assertFalse(secretFile.exists())
        assertEquals(BiometricUnlock.noticeFor(BiometricOffReason.KEY_INVALIDATED), s.notice)
        assertFalse(s.notice!!.contains("Exception"))
        vm.unlock(password.toCharArray())
        assertEquals(UnlockUiState.Success, vm.uiState.value)
    }

    @Test
    fun `Settings, the unlock screen and the return to the foreground all reach the same Off`() {
        val owner = object : androidx.lifecycle.LifecycleOwner {
            override val lifecycle: androidx.lifecycle.Lifecycle get() = throw UnsupportedOperationException()
        }
        val paths = linkedMapOf<String, () -> Unit>(
            "settings" to { BiometricSettingsViewModel(biometric).refresh() },
            "unlock" to { UnlockViewModel(holder, biometric).canUseBiometrics() },
            "unlock button" to { UnlockViewModel(holder, biometric).unlockWithBiometrics(prompt) },
            "foreground" to {
                io.gaelium.wallet.security.AppLifecycleObserver(
                    holder,
                    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.test.StandardTestDispatcher()),
                    now = { 0L },
                    onForeground = { biometric.refresh() },
                ).onStart(owner)
            },
        )
        val results = paths.mapValues { (_, path) ->
            tmp.root.listFiles()!!.forEach { it.deleteRecursively() } // a fresh phone for each path
            enrolled = true
            prompt.calls = 0
            wire()
            newWalletLocked()
            enable()
            removeOnlyFingerprint()
            path()
            assertEquals("only the enable prompt", 1, prompt.calls)
            seen()
        }
        results.forEach { (name, result) -> assertEquals(name, offForGood, result) }
    }

    // ==== helpers ====

    /** Makes account [index] the remembered active one, as a previous session would have. */
    private fun WalletStateHolder.selectAccountAfterUnlock(index: Int) = runBlocking {
        unlock(password.toCharArray())
        selectAccount(index)
        lock()
    }

    @Test
    fun `password bytes are encoded and decoded without loss`() {
        val pw = "pässwörd € 10 chars".toCharArray()
        val bytes = BiometricUnlock.encodeUtf8(pw)
        assertNotNull(bytes)
        assertEquals(String(pw), String(BiometricUnlock.decodeUtf8(bytes)))
    }
}
