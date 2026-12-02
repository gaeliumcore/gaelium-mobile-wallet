package io.gaelium.wallet.notify

import io.gaelium.wallet.backup.WalletBackupService
import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.tls.ServerFingerprint
import io.gaelium.wallet.state.ActiveAccountStore
import io.gaelium.wallet.state.PaymentWatchBridge
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.tx.RawTransactionSource
import io.gaelium.wallet.tx.TipHeightSource
import io.gaelium.wallet.tx.TransactionBroadcaster
import io.gaelium.wallet.tx.UtxoSource
import io.gaelium.wallet.ui.send.SendUiState
import io.gaelium.wallet.ui.send.SendViewModel
import io.gaelium.wallet.ui.settings.PaymentNotificationsViewModel
import io.gaelium.wallet.wallet.WalletRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.bitcoinj.core.Address
import org.bitcoinj.core.Coin
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.core.Transaction
import org.bitcoinj.core.TransactionInput
import org.bitcoinj.core.TransactionOutPoint
import org.bitcoinj.core.Utils
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Payment notifications on the application side: a send made in the app, with
 * its change, through the real Send screen logic), turning the option
 * off, replacement, restore, restore previous, and the list following
 * the accounts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PaymentWatchAppTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val password = "payment watch pw"
    private val chain = WatchTestChain()
    private val params = chain.params
    private val notifier = RecordingNotifier()
    private lateinit var store: PaymentWatchStore
    private lateinit var holder: WalletStateHolder
    private val scope = CoroutineScope(Job() + dispatcher)

    /** Scheduler that records what was asked, in order. */
    private class FakeScheduler : PaymentWorkScheduler {
        val events = mutableListOf<String>()
        var scheduled = false
        override fun schedule() { events += "schedule"; scheduled = true }
        override fun cancel() { events += "cancel"; scheduled = false }
    }

    private val scheduler = FakeScheduler()

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        store = PaymentWatchStore(tmp.root)
        // The production wiring of GaeliumApplication for payment notifications.
        holder = WalletStateHolder(
            tmp.root, dispatcher, activeAccountStore = ActiveAccountStore.InMemory(),
            onStoredWalletReplaced = { store.clearAccounts() },
        )
        PaymentWatchBridge(holder, store, dispatcher).start(scope)
    }

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    private fun pass() = runBlocking { PaymentChecker(store, chain, notifier).runPass() }

    private fun unlocked() = holder.state.value as WalletState.Unlocked

    private fun walletWith(accounts: Int) = runBlocking {
        holder.createNew("Main", password.toCharArray())
        repeat(accounts - 1) { holder.addAccount(password.toCharArray()) }
    }

    private fun settings() = PaymentNotificationsViewModel(holder, store, scheduler, dispatcher)

    // ==== 4. sends made by the app ====

    private val parents = HashMap<String, String>()

    private fun coinTo(address: String, sats: Long): List<Utxo> {
        val tx = Transaction(params)
        tx.addInput(TransactionInput(params, tx, ByteArray(0), TransactionOutPoint(params, 0, Sha256Hash.wrap(String.format("%064x", 77)))))
        tx.addOutput(Coin.valueOf(sats), Address.fromString(params, address))
        parents[tx.txId.toString()] = Utils.HEX.encode(tx.bitcoinSerialize())
        chain.publish(tx, 100, address) // part of the starting point
        return listOf(Utxo(tx.txId.toString(), 0, 100, sats))
    }

    /** Sends [gael] from account 1 to [to] through the Send screen logic, as a user would. */
    private fun sendFromAccount1(to: String, gael: String, coins: List<Utxo>): Transaction = runBlocking {
        var broadcastHex = ""
        val vm = SendViewModel(
            walletStateHolder = holder,
            electrumClient = ElectrumClient(ServerPool(listOf(ServerFingerprint("stub", 50002, ByteArray(32)))), refusing, ioDispatcher = dispatcher),
            rawTransactionSource = RawTransactionSource { parents.getValue(it) },
            utxoSource = UtxoSource { coins },
            tipSource = TipHeightSource { 10_000L },
            broadcaster = TransactionBroadcaster { hex ->
                broadcastHex = hex
                // Recorded before the broadcast, never after.
                assertTrue(store.sentTxids().isNotEmpty())
                Transaction(params, Utils.HEX.decode(hex)).txId.toString()
            },
            sentTxids = { store.recordSent(it) },
        )
        vm.onRecipientChange(to)
        vm.onAmountChange(gael)
        vm.onContinueClicked()
        val plan = (vm.uiState.value.confirmation as SendUiState.Confirmation.Ready).plan
        vm.onConfirmClicked()
        assertTrue(vm.uiState.value.broadcastState is SendUiState.BroadcastState.Success)
        assertEquals(plan.hex, broadcastHex)
        plan.transaction
    }

    @Test
    fun `a send made in the app, change included, is never notified`() {
        walletWith(accounts = 2)
        val a1 = unlocked().wallet.addressOf(0)
        val a2 = unlocked().wallet.addressOf(1)
        val coins = coinTo(a1, 10_00000000)
        settings().enable()
        pass() // starting point
        val outside = chain.newAddress().second

        val toOutside = sendFromAccount1(outside, "2", coins)
        assertTrue(toOutside.outputs.any { it.scriptPubKey.getToAddress(params).toString() == a1 }) // change
        chain.publish(toOutside, 0, a1)
        pass()
        assertTrue(notifier.shown.isEmpty())

        // Between two accounts of the wallet: account 2 receives, but the app sent it.
        val toAccount2 = sendFromAccount1(a2, "3", coins)
        chain.publish(toAccount2, 0, a1, a2)
        pass()
        assertTrue(notifier.shown.isEmpty())
        assertTrue(toAccount2.txId.toString() in store.sentTxids())

        // Control: the same kind of payment from outside is notified.
        chain.publish(chain.payment(a2, 3_00000000), 0, a2)
        pass()
        assertEquals("Account 2", notifier.shown.single().accountName)
    }

    @Test
    fun `with the option off a send records nothing`() {
        walletWith(accounts = 1)
        val a1 = unlocked().wallet.addressOf(0)
        var recorded = 0
        val coins = coinTo(a1, 5_00000000)
        runBlocking {
            val vm = SendViewModel(
                walletStateHolder = holder,
                electrumClient = ElectrumClient(ServerPool(listOf(ServerFingerprint("stub", 50002, ByteArray(32)))), refusing, ioDispatcher = dispatcher),
                rawTransactionSource = RawTransactionSource { parents.getValue(it) },
                utxoSource = UtxoSource { coins },
                tipSource = TipHeightSource { 10_000L },
                broadcaster = TransactionBroadcaster { "x" },
                sentTxids = { recorded++; store.recordSent(it) },
            )
            vm.onRecipientChange(chain.newAddress().second)
            vm.onAmountChange("1")
            vm.onContinueClicked()
            vm.onConfirmClicked()
        }
        assertEquals(1, recorded) // asked, and refused by the store since the option is off
        assertFalse(store.directory.exists())
    }

    // ==== 7. turning the option off ====

    @Test
    fun `turning the option on keeps public addresses, turning it off cancels the work and erases everything`() {
        walletWith(accounts = 3)
        val vm = settings()
        assertFalse(vm.enabled.value)
        vm.enable()
        assertTrue(vm.enabled.value)
        assertTrue(scheduler.scheduled)
        assertEquals(unlocked().wallet.allAddresses(), store.accounts().map { it.address })
        assertEquals(listOf("Main", "Account 2", "Account 3"), store.accounts().map { it.name })
        store.recordSent("cd".repeat(32))

        // Only public data: no private key of any account is in the stored file.
        val text = File(store.directory, PaymentWatchStore.FILE_NAME).readText()
        (0 until unlocked().wallet.accountCount).forEach { i ->
            assertFalse(text.contains(unlocked().wallet.keyAt(i).privateKeyWif))
        }

        vm.disable()
        assertFalse(vm.enabled.value)
        assertEquals(listOf("schedule", "cancel"), scheduler.events) // cancelled first, then erased
        assertFalse(store.directory.exists())
        assertFalse(store.isEnabled())
        assertTrue(store.accounts().isEmpty())
        assertTrue(store.sentTxids().isEmpty())
        // A late pass has nothing to work on and writes nothing.
        assertEquals(PassReport(0, 0, 0), pass())
        assertFalse(store.directory.exists())
    }

    // ==== 8. replacement, restore, restore previous ====

    /** The list holds exactly [wallet]'s addresses, each with a NEW starting point. */
    private fun assertRebuiltFor(addresses: List<String>, oldTokens: Set<String>) {
        assertTrue(store.isEnabled())
        assertEquals(addresses, store.accounts().map { it.address })
        store.accounts().forEach {
            assertTrue(it.needsStart)
            assertFalse(it.token in oldTokens)
        }
        assertTrue(store.sentTxids().isEmpty())
    }

    @Test
    fun `replacing the wallet erases the list, then it holds only the new wallet with a new starting point`() = runBlocking {
        walletWith(accounts = 2)
        settings().enable()
        pass()
        store.recordSent("ef".repeat(32))
        val old = store.accounts()
        holder.lock()
        holder.authorizeReplacementWithPassword(password.toCharArray())
        holder.createNew("New", "new password 1".toCharArray())
        val now = unlocked().wallet.allAddresses()
        assertTrue(now.none { a -> old.any { it.address == a } })
        assertRebuiltFor(now, old.map { it.token }.toSet())
    }

    @Test
    fun `restoring a backup erases the list, even for the same addresses`() = runBlocking {
        walletWith(accounts = 2)
        val backup = WalletBackupService(tmp.root, holder).createBackup()
        settings().enable()
        pass()
        val old = store.accounts()
        holder.lock()
        holder.authorizeReplacementWithPassword(password.toCharArray())
        holder.restoreFromBackup(backup, password.toCharArray())
        assertRebuiltFor(old.map { it.address }, old.map { it.token }.toSet())
    }

    @Test
    fun `restore previous wallet erases the list, rebuilt at the next unlock`() = runBlocking {
        walletWith(accounts = 1)
        val firstAddress = unlocked().wallet.addressOf(0)
        holder.lock()
        holder.authorizeReplacementWithPassword(password.toCharArray())
        holder.createNew("Second", password.toCharArray()) // keeps the first as previous
        settings().enable()
        store.recordSent("ab".repeat(32))
        val old = store.accounts()
        holder.lock()
        assertTrue(holder.hasPreviousWallet())
        holder.swapWithPreviousWallet()
        // Locked now: erased, nothing rebuilt yet.
        assertTrue(store.isEnabled())
        assertTrue(store.accounts().isEmpty())
        assertTrue(store.sentTxids().isEmpty())
        holder.unlock(password.toCharArray())
        assertRebuiltFor(listOf(firstAddress), old.map { it.token }.toSet())
    }

    // ==== the list follows the accounts ====

    @Test
    fun `the list follows add, rename and delete, a rename keeps the state`() = runBlocking {
        walletWith(accounts = 1)
        settings().enable()
        pass()
        val first = store.accounts().single()
        assertFalse(first.needsStart)

        holder.addAccount(password.toCharArray(), "Mining")
        assertEquals(listOf("Main", "Mining"), store.accounts().map { it.name })
        assertTrue(store.accounts()[1].needsStart) // new address, new starting point

        holder.renameAccount(0, "Savings", password.toCharArray())
        val renamed = store.accounts()[0]
        assertEquals("Savings", renamed.name)
        assertEquals(first.token, renamed.token)
        assertFalse(renamed.needsStart)

        holder.deleteAccount(1, password.toCharArray())
        assertEquals(listOf(first.address), store.accounts().map { it.address })
    }

    @Test
    fun `with the option off the accounts are not kept anywhere`() = runBlocking {
        walletWith(accounts = 2)
        holder.addAccount(password.toCharArray())
        holder.lock()
        holder.unlock(password.toCharArray())
        assertFalse(store.directory.exists())
    }

    @Test
    fun `the state lives outside wallets, the only folder of a phone transfer`() {
        walletWith(accounts = 1)
        settings().enable()
        val walletsDir = File(tmp.root, WalletRepository.WALLET_DIR).canonicalFile
        val state = File(store.directory, PaymentWatchStore.FILE_NAME).canonicalFile
        assertTrue(state.isFile)
        assertNotEquals(walletsDir, state.parentFile)
        assertFalse(state.path.startsWith(walletsDir.path + File.separator))
        assertEquals(File(tmp.root, "payment-watch").canonicalPath, state.parentFile!!.path)

        val rules = File("src/main/res/xml/data_extraction_rules.xml").readText()
        val transfer = rules.substringAfter("<device-transfer>").substringBefore("</device-transfer>")
        val includes = Regex("<include[^>]*/>").findAll(transfer).map { it.value }.toList()
        assertEquals(listOf("<include domain=\"file\" path=\"wallets/\" />"), includes)
    }

    private val refusing = object : ConnectionFactory {
        override fun connect(server: ServerFingerprint) = throw java.io.IOException("no network in tests")
    }
}
