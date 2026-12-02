package io.gaelium.wallet.ui.replace

import io.gaelium.wallet.backup.WalletBackupService
import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.ui.create.CreateWalletUiState
import io.gaelium.wallet.ui.create.CreateWalletViewModel
import io.gaelium.wallet.ui.importwallet.ImportWalletUiState
import io.gaelium.wallet.ui.importwallet.ImportWalletViewModel
import io.gaelium.wallet.ui.restore.RestoreWalletUiState
import io.gaelium.wallet.ui.restore.RestoreWalletViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Replacement screen and the three screens that can replace a wallet
 * are tested here. Every key is generated on the fly.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReplaceWalletViewModelTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private lateinit var holder: WalletStateHolder
    private lateinit var before: ByteArray

    private val walletFile get() = File(tmp.root, "wallets/default.wallet")
    private val previousFile get() = File(tmp.root, "wallets/previous.wallet")

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        holder = WalletStateHolder(tmp.root, dispatcher)
        runBlocking { holder.createNew("old", "old-password".toCharArray()) }
        holder.lock()
        before = walletFile.readBytes()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun assertNothingReplaced() {
        assertArrayEquals("Stored wallet must be byte-identical", before, walletFile.readBytes())
        assertFalse("No previous copy", previousFile.exists())
    }

    private fun backup(): io.gaelium.wallet.backup.WalletBackupFile {
        val dir = tmp.newFolder()
        val src = WalletStateHolder(dir, dispatcher)
        runBlocking { src.createNew("from-backup", "backup-password".toCharArray()) }
        return WalletBackupService(dir, src).createBackup()
    }

    // ---- 1. the three screens, without confirmation ----

    @Test
    fun `create without confirmation replaces nothing`() {
        val vm = CreateWalletViewModel(holder)
        vm.create("new", "new-password-1".toCharArray(), "new-password-1".toCharArray())
        assertEquals(CreateWalletUiState.Error(CreateWalletViewModel.NOT_CONFIRMED_MESSAGE), vm.uiState.value)
        assertNothingReplaced()
    }

    @Test
    fun `import without confirmation replaces nothing`() {
        val wif = GaeliumKeyGenerator.generate(GaeliumMainNetParams.instance).privateKeyWif
        val vm = ImportWalletViewModel(holder)
        vm.import("imported", wif.toCharArray(), "new-password-1".toCharArray(), "new-password-1".toCharArray())
        assertEquals(ImportWalletUiState.Error(ImportWalletViewModel.NOT_CONFIRMED_MESSAGE), vm.uiState.value)
        assertNothingReplaced()
    }

    @Test
    fun `restore without confirmation replaces nothing`() {
        val svc = WalletBackupService(tmp.root, holder)
        val vm = RestoreWalletViewModel(holder, svc)
        vm.onFileSelected(svc.serializeBackup(backup()))
        vm.restore("backup-password".toCharArray())
        assertEquals(RestoreWalletUiState.Error(RestoreWalletViewModel.NOT_CONFIRMED_MESSAGE), vm.uiState.value)
        assertNothingReplaced()
    }

    // ---- 2. path (a) ----

    @Test
    fun `path a with a wrong password is refused and the state is unchanged`() {
        val vm = ReplaceWalletViewModel(holder)
        vm.chooseKnownPassword()
        vm.submitCurrentPassword("wrong-password".toCharArray())

        assertEquals(
            ReplaceWalletUiState.EnterPassword(ReplaceWalletViewModel.WRONG_PASSWORD_MESSAGE),
            vm.uiState.value,
        )
        assertEquals(WalletState.Locked, holder.state.value)
        val create = CreateWalletViewModel(holder)
        create.create("new", "new-password-1".toCharArray(), "new-password-1".toCharArray())
        assertTrue(create.uiState.value is CreateWalletUiState.Error)
        assertNothingReplaced()
    }

    @Test
    fun `path a then create replaces and keeps the previous wallet`() {
        val vm = ReplaceWalletViewModel(holder)
        assertEquals(ReplaceWalletUiState.Warning, vm.uiState.value)
        vm.chooseKnownPassword()
        vm.submitCurrentPassword("old-password".toCharArray())
        assertEquals(ReplaceWalletUiState.Authorized, vm.uiState.value)

        val create = CreateWalletViewModel(holder)
        create.create("new", "new-password-1".toCharArray(), "new-password-1".toCharArray())
        assertEquals(CreateWalletUiState.Success, create.uiState.value)
        assertTrue("The kept-previous message must be shown", create.previousWalletKept)
        assertArrayEquals(before, previousFile.readBytes())
    }

    @Test
    fun `path a on a corrupted file says so and points to path b`() {
        walletFile.writeText("{ damaged")
        val vm = ReplaceWalletViewModel(holder)
        vm.chooseKnownPassword()
        vm.submitCurrentPassword("old-password".toCharArray())
        assertEquals(
            ReplaceWalletUiState.EnterPassword(ReplaceWalletViewModel.CORRUPTED_MESSAGE),
            vm.uiState.value,
        )
        assertEquals("{ damaged", walletFile.readText())
    }

    // ---- 3. path (b) ----

    @Test
    fun `path b accepts only REPLACE exactly`() {
        val vm = ReplaceWalletViewModel(holder)
        vm.chooseForgotPassword()
        for (typed in listOf("replace", "Replace", " REPLACE", "")) {
            vm.submitConfirmationWord(typed)
            assertEquals(
                "'$typed' must be refused",
                ReplaceWalletUiState.ForgotPassword(ReplaceWalletViewModel.WRONG_WORD_MESSAGE),
                vm.uiState.value,
            )
            val create = CreateWalletViewModel(holder)
            create.create("new", "new-password-1".toCharArray(), "new-password-1".toCharArray())
            assertTrue(create.uiState.value is CreateWalletUiState.Error)
        }
        assertNothingReplaced()

        vm.submitConfirmationWord("REPLACE")
        assertEquals(ReplaceWalletUiState.Authorized, vm.uiState.value)
    }

    @Test
    fun `path b then restore replaces and keeps the previous wallet`() {
        val vm = ReplaceWalletViewModel(holder)
        vm.chooseForgotPassword()
        vm.submitConfirmationWord("REPLACE")

        val svc = WalletBackupService(tmp.root, holder)
        val restore = RestoreWalletViewModel(holder, svc)
        restore.onFileSelected(svc.serializeBackup(backup()))
        restore.restore("backup-password".toCharArray())

        assertEquals(RestoreWalletUiState.Success, restore.uiState.value)
        assertTrue(restore.previousWalletKept)
        assertArrayEquals(before, previousFile.readBytes())
    }

    @Test
    fun `opening the replacement screen drops an earlier authorization`() {
        assertTrue(holder.authorizeReplacementWithConfirmationWord("REPLACE"))
        ReplaceWalletViewModel(holder) // user opened the screen again
        val create = CreateWalletViewModel(holder)
        create.create("new", "new-password-1".toCharArray(), "new-password-1".toCharArray())
        assertTrue(create.uiState.value is CreateWalletUiState.Error)
        assertNothingReplaced()
    }

    @Test
    fun `without a stored wallet the replacement screen asks nothing`() {
        val empty = WalletStateHolder(tmp.newFolder(), dispatcher)
        assertEquals(ReplaceWalletUiState.Authorized, ReplaceWalletViewModel(empty).uiState.value)
    }

    @Test
    fun `the older-copy warning is shown only when an older copy is kept`() {
        // No previous.wallet yet: the line is absent.
        assertFalse(ReplaceWalletViewModel(holder).olderCopyWillBeReplaced)

        // A confirmed replacement creates previous.wallet.
        assertTrue(holder.authorizeReplacementWithConfirmationWord("REPLACE"))
        runBlocking { holder.createNew("second", "pw-second-123".toCharArray()) }
        assertTrue(previousFile.exists())

        // Now the line is shown.
        assertTrue(ReplaceWalletViewModel(holder).olderCopyWillBeReplaced)
        assertEquals(
            "An older wallet copy is already kept on this phone. It will be deleted and replaced by the current wallet.",
            ReplaceWalletViewModel.OLDER_COPY_REPLACED_MESSAGE,
        )
    }
}
