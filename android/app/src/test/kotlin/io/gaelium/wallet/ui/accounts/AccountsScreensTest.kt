package io.gaelium.wallet.ui.accounts

import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.electrum.ElectrumSubscriptionClient
import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.tls.ServerFingerprint
import io.gaelium.wallet.state.ActiveAccountStore
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.tx.CoinSummary
import io.gaelium.wallet.tx.HistoryFetcher
import io.gaelium.wallet.tx.HistoryPage
import io.gaelium.wallet.tx.RawTransactionSource
import io.gaelium.wallet.tx.TipHeightSource
import io.gaelium.wallet.tx.TransactionBroadcaster
import io.gaelium.wallet.tx.UtxoSource
import io.gaelium.wallet.ui.common.CoinSummarySource
import io.gaelium.wallet.ui.home.HomeUiState
import io.gaelium.wallet.ui.home.HomeViewModel
import io.gaelium.wallet.ui.importwallet.ImportWalletUiState
import io.gaelium.wallet.ui.importwallet.ImportWalletViewModel
import io.gaelium.wallet.ui.navigation.Destinations
import io.gaelium.wallet.ui.navigation.splashActionRoute
import io.gaelium.wallet.ui.replace.ReplaceTarget
import io.gaelium.wallet.ui.send.SendUiState
import io.gaelium.wallet.ui.send.SendViewModel
import io.gaelium.wallet.ui.showkey.QrBitmapEncoder
import io.gaelium.wallet.ui.showkey.ShowPrivateKeyUiState
import io.gaelium.wallet.ui.showkey.ShowPrivateKeyViewModel
import io.gaelium.wallet.wallet.Wallet
import io.gaelium.wallet.wallet.WalletException
import io.gaelium.wallet.wallet.WalletRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.bitcoinj.core.Address
import org.bitcoinj.core.Coin
import org.bitcoinj.core.ECKey
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.core.Transaction
import org.bitcoinj.core.TransactionInput
import org.bitcoinj.core.TransactionOutPoint
import org.bitcoinj.core.Utils
import org.bitcoinj.script.Script
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The accounts screens (selector, Settings > Accounts, add,
 * delete, names shown). Keys generated on the fly or derived from public
 * strings, fake server: nothing leaves the machine, no real key.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountsScreensTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val params = GaeliumMainNetParams.instance
    private val password = "accounts screens pw"
    private val store = ActiveAccountStore.InMemory()

    @Before
    fun setup() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun holder(accounts: Int): WalletStateHolder = runBlocking {
        val h = WalletStateHolder(tmp.root, dispatcher, activeAccountStore = store)
        h.createNew("Main", password.toCharArray())
        repeat(accounts - 1) { h.addAccount(password.toCharArray()) }
        h
    }

    private fun unlocked(h: WalletStateHolder) = h.state.value as WalletState.Unlocked
    private fun walletFile() = File(File(tmp.root, WalletRepository.WALLET_DIR), WalletRepository.DEFAULT_WALLET_FILENAME)
    private fun previousFile() = File(File(tmp.root, WalletRepository.WALLET_DIR), WalletRepository.PREVIOUS_WALLET_FILENAME)

    /** Balances by address; an address absent from the map fails to load. */
    private fun balances(byAddress: Map<String, Long>) = CoinSummarySource { address ->
        val sats = byAddress[address] ?: throw java.io.IOException("server unreachable")
        CoinSummary(listOf(Utxo("33".repeat(32), 0, 100, sats)), emptyList(), emptyList())
    }

    private fun accountsVm(h: WalletStateHolder, byAddress: Map<String, Long> = emptyMap()) =
        AccountsViewModel(h, balances(byAddress))

    private fun pool() = ServerPool(listOf(ServerFingerprint("stub", 50002, ByteArray(32))))
    private val refusing = object : ConnectionFactory {
        override fun connect(server: ServerFingerprint) = throw java.io.IOException("no network in tests")
    }

    private fun homeVm(h: WalletStateHolder, asked: MutableList<String>) = HomeViewModel(
        walletStateHolder = h,
        electrumClient = ElectrumClient(pool(), refusing, ioDispatcher = dispatcher),
        subscriptionClient = ElectrumSubscriptionClient(
            serverPool = pool(), connectionFactory = refusing, autoReconnect = false,
            transportFactory = { throw java.io.IOException("noop") }, ioDispatcher = dispatcher,
        ),
        summarySource = CoinSummarySource { address ->
            asked += address
            CoinSummary(emptyList(), emptyList(), emptyList())
        },
        historyFetcher = HistoryFetcher { _, _, _, _ -> HistoryPage(emptyList(), 0) },
    )

    // ---- Send, with coins of a key derived from a public string ----

    private fun testKey(label: String) = ECKey.fromPrivate(Sha256Hash.hash(label.toByteArray()))
    private val parents = HashMap<String, String>()

    private fun coinsOf(key: ECKey, values: List<Long>): List<Utxo> {
        val tx = Transaction(params)
        tx.addInput(TransactionInput(params, tx, ByteArray(0), TransactionOutPoint(params, 0, Sha256Hash.wrap("44".repeat(32)))))
        values.forEach { tx.addOutput(Coin.valueOf(it), Address.fromKey(params, key, Script.ScriptType.P2PKH)) }
        parents[tx.txId.toString()] = Utils.HEX.encode(tx.bitcoinSerialize())
        return values.indices.map { Utxo(tx.txId.toString(), it, 100, values[it]) }
    }

    private fun preparedSend(h: WalletStateHolder, coins: Map<String, List<Utxo>>): SendUiState.Confirmation.Ready {
        val vm = SendViewModel(
            walletStateHolder = h,
            electrumClient = ElectrumClient(pool(), refusing),
            rawTransactionSource = RawTransactionSource { parents.getValue(it) },
            utxoSource = UtxoSource { coins[it] ?: emptyList() },
            tipSource = TipHeightSource { 10_000L },
            broadcaster = TransactionBroadcaster { "unused" },
        )
        vm.onRecipientChange(Address.fromKey(params, testKey("m11b-recipient"), Script.ScriptType.P2PKH).toString())
        vm.onAmountChange("0.5")
        vm.onContinueClicked()
        return vm.uiState.value.confirmation as SendUiState.Confirmation.Ready
    }

    // ==== 1. one account: no selector, no From line, no name ====

    @Test
    fun `one account - no selector, no From line, no account name anywhere`() {
        val h = WalletStateHolder(tmp.root, dispatcher, activeAccountStore = store)
        val key = testKey("m11b-one-account")
        runBlocking { h.importFromWif(key.getPrivateKeyAsWiF(params).toCharArray(), "Main", password.toCharArray()) }
        val accounts = accountsVm(h)
        assertFalse(accounts.showSelector.value)
        assertEquals(1, accounts.accounts.value.size)

        val ready = preparedSend(h, mapOf(unlocked(h).activeAddress to coinsOf(key, listOf(100_000_000L))))
        assertNull("no From line with one account", fromAccountName(ready.plan))

        val show = ShowPrivateKeyViewModel(h, QrBitmapEncoder { null })
        assertNull(show.accountLabel.value)
        assertNull(accountLabelFor(unlocked(h).wallet, 0)) // what Receive shows
    }

    // ==== 2. two accounts: selector, switch, everything follows ====

    @Test
    fun `two accounts - selector visible, the list shows name, 6 plus 6 address and balance loaded at opening`() {
        val h = holder(accounts = 2)
        runBlocking { h.renameAccount(1, "Savings", password.toCharArray()) }
        val w = unlocked(h).wallet
        val vm = accountsVm(h, mapOf(w.addressOf(0) to 150_000_000L, w.addressOf(1) to 2_500_000L))
        assertTrue(vm.showSelector.value)
        val items = vm.accounts.value
        assertEquals(listOf("Main", "Savings"), items.map { it.name })
        assertEquals(listOf(true, false), items.map { it.isActive })
        val a = w.addressOf(1)
        assertEquals(a.take(6) + "…" + a.takeLast(6), items[1].shortAddress)
        assertTrue("balances are not loaded before the list opens", vm.balances.value.isEmpty())
        vm.loadBalances()
        assertEquals(AccountBalance.Loaded(150_000_000L), vm.balances.value[w.addressOf(0)])
        assertEquals(AccountBalance.Loaded(2_500_000L), vm.balances.value[a])
        assertEquals("0.02500000 GAEL", balanceText(vm.balances.value[a]))
    }

    @Test
    fun `two accounts - choosing an account makes it active and Home, Send, Receive and the key follow`() {
        val h = WalletStateHolder(tmp.root, dispatcher, activeAccountStore = store)
        val k1 = testKey("m11b-two-accounts-1")
        val k2 = testKey("m11b-two-accounts-2")
        runBlocking {
            h.importFromWif(k1.getPrivateKeyAsWiF(params).toCharArray(), "Main", password.toCharArray())
            h.addAccountFromWif(k2.getPrivateKeyAsWiF(params).toCharArray(), password.toCharArray(), "Second")
        }
        val w = unlocked(h).wallet
        val asked = mutableListOf<String>()
        val home = homeVm(h, asked)
        val accounts = accountsVm(h)
        val show = ShowPrivateKeyViewModel(h, QrBitmapEncoder { null })
        assertEquals("Main", show.accountLabel.value)

        accounts.select(1)

        assertEquals(1, unlocked(h).activeAccount)
        assertEquals(listOf(false, true), accounts.accounts.value.map { it.isActive })
        assertEquals(w.addressOf(1), asked.last())
        assertEquals(w.addressOf(1), (home.uiState.value as HomeUiState.Success).address)
        assertEquals("Second", accountLabelFor(unlocked(h).wallet, unlocked(h).activeAccount)) // Receive
        assertEquals(w.addressOf(1), unlocked(h).activeAddress)
        assertEquals("Second", show.accountLabel.value)
        show.verifyAndReveal(password.toCharArray())
        val revealed = show.uiState.value as ShowPrivateKeyUiState.Revealed
        assertEquals(w.addressOf(1), GaeliumKeyGenerator.fromWif(revealed.wif.toCharArray()).address.toString())

        val ready = preparedSend(h, mapOf(w.addressOf(1) to coinsOf(k2, listOf(100_000_000L))))
        assertEquals(1, ready.plan.account)
    }

    @Test
    fun `a balance that arrives after the accounts changed is discarded`() = runBlocking {
        val h = holder(accounts = 2)
        val gate = io.gaelium.wallet.testutil.LateResultGate<CoinSummary>()
        val vm = AccountsViewModel(h, CoinSummarySource { gate.await() })
        vm.loadBalances()
        h.addAccount(password.toCharArray()) // a new wallet instance
        gate.release(CoinSummary(listOf(Utxo("55".repeat(32), 0, 100, 9L)), emptyList(), emptyList()))
        assertTrue(vm.balances.value.values.none { it is AccountBalance.Loaded })
        assertEquals(3, vm.accounts.value.size)
    }

    // ==== 3. Add account: wallet password, added, nothing replaced, no replacement authorization ====

    @Test
    fun `add account - create asks for the wallet password, adds, replaces nothing, no replacement authorization`() {
        val h = holder(accounts = 1)
        val before = walletFile().readBytes()
        val vm = AddAccountViewModel(h, AddAccountMode.CREATE)

        vm.add("", CharArray(0), "not the password".toCharArray())
        assertEquals(AddAccountUiState.Error("Wrong password"), vm.uiState.value)
        assertArrayEquals(before, walletFile().readBytes())
        assertEquals(1, unlocked(h).wallet.accountCount)

        vm.add("Travel", CharArray(0), password.toCharArray())
        assertEquals(AddAccountUiState.Added(1, "Travel"), vm.uiState.value)
        assertEquals(listOf("Main", "Travel"), (0..1).map { unlocked(h).wallet.accountName(it) })
        assertFalse("nothing replaced, no previous wallet", previousFile().exists())
        assertFalse("no replacement authorization created", h.hasPendingReplacementAuthorization())
        assertEquals("the added account is the active one", 1, unlocked(h).activeAccount)
        assertEquals("Travel is now the active account", addedAccountMessage("Travel"))
        // Without an authorization, a replacement is still refused.
        try {
            runBlocking { h.createNew("Other", "another password".toCharArray()) }
            fail("a replacement went through without the replacement screen")
        } catch (_: WalletException.AlreadyExists) {
        }
        assertEquals(2, WalletStateHolder(tmp.root, dispatcher).let { fresh ->
            runBlocking { fresh.unlock(password.toCharArray()) }
            unlocked(fresh).wallet.accountCount
        })
    }

    @Test
    fun `add account - import adds the key as a new account, the wallet stays, no replacement authorization consumed`() = runBlocking {
        val h = holder(accounts = 1)
        val firstAddress = unlocked(h).wallet.addressOf(0)
        h.authorizeReplacementWithPassword(password.toCharArray()) // pending replacement authorization
        assertTrue(h.hasPendingReplacementAuthorization())
        val key = GaeliumKeyGenerator.generate(params)
        val vm = AddAccountViewModel(h, AddAccountMode.IMPORT)

        vm.add("", normalizeWifInput("  gaelium:${key.privateKeyWif}?label=x \n").toCharArray(), password.toCharArray())

        assertEquals(AddAccountUiState.Added(1, "Account 2"), vm.uiState.value)
        val w = unlocked(h).wallet
        assertEquals(listOf(firstAddress, key.address.toString()), w.allAddresses())
        assertEquals("the imported account is the active one", 1, unlocked(h).activeAccount)
        assertEquals(key.address.toString(), unlocked(h).activeAddress)
        assertFalse(previousFile().exists())
        assertTrue("the replacement authorization was not consumed", h.hasPendingReplacementAuthorization())
    }

    @Test
    fun `add account - a key already in the wallet and the 21st account each have a clear message`() = runBlocking {
        val h = holder(accounts = 1)
        val key = GaeliumKeyGenerator.generate(params)
        h.addAccountFromWif(key.privateKeyWif.toCharArray(), password.toCharArray())
        val before = walletFile().readBytes()
        val vm = AddAccountViewModel(h, AddAccountMode.IMPORT)
        vm.add("", key.privateKeyWif.toCharArray(), password.toCharArray())
        assertEquals(AddAccountUiState.Error("This key is already in the wallet (account 2)"), vm.uiState.value)
        vm.add("", "not a key".toCharArray(), password.toCharArray())
        assertEquals(AddAccountUiState.Error("Invalid private key"), vm.uiState.value)
        assertArrayEquals(before, walletFile().readBytes())

        repeat(Wallet.MAX_KEYS - 2) { h.addAccount(password.toCharArray()) }
        assertEquals(20, unlocked(h).wallet.accountCount)
        val full = walletFile().readBytes()
        val create = AddAccountViewModel(h, AddAccountMode.CREATE)
        create.add("", CharArray(0), password.toCharArray())
        assertEquals(AddAccountUiState.Error("A wallet holds at most 20 accounts"), create.uiState.value)
        assertArrayEquals(full, walletFile().readBytes())
        assertEquals(AddAccountViewModel.LIMIT_MESSAGE, "A wallet holds at most 20 accounts")
    }

    @Test
    fun `add account - the screens say ADD, not import a wallet`() {
        assertEquals("Create new account", addAccountTitle(AddAccountMode.CREATE))
        assertEquals("Import private key", addAccountTitle(AddAccountMode.IMPORT))
        for (mode in AddAccountMode.entries) {
            assertNotEquals("Import a wallet", addAccountTitle(mode))
            assertTrue(addAccountExplanation(mode).contains("added to this wallet"))
            assertEquals(mode, AddAccountMode.fromRouteName(Destinations.addAccount(mode).removePrefix("add_account/")))
        }
    }

    // ==== 4. Splash import with a wallet still goes through the replacement screen ====

    @Test
    fun `import from the start screen with a stored wallet still goes through the replacement screen`() = runBlocking {
        assertEquals("replace/import", splashActionRoute(hasPersisted = true, target = ReplaceTarget.IMPORT))
        assertEquals(Destinations.IMPORT, splashActionRoute(hasPersisted = false, target = ReplaceTarget.IMPORT))
        assertEquals("replace/create", splashActionRoute(true, ReplaceTarget.CREATE))
        assertEquals("replace/restore", splashActionRoute(true, ReplaceTarget.RESTORE))

        val h = holder(accounts = 2)
        h.lock()
        val before = walletFile().readBytes()
        val key = GaeliumKeyGenerator.generate(params)
        val noAuth = ImportWalletViewModel(h)
        noAuth.import("New", key.privateKeyWif.toCharArray(), "new password 1".toCharArray(), "new password 1".toCharArray())
        assertEquals(ImportWalletUiState.Error(ImportWalletViewModel.NOT_CONFIRMED_MESSAGE), noAuth.uiState.value)
        assertArrayEquals(before, walletFile().readBytes())

        h.authorizeReplacementWithPassword(password.toCharArray())
        val authorized = ImportWalletViewModel(h)
        authorized.import("New", key.privateKeyWif.toCharArray(), "new password 1".toCharArray(), "new password 1".toCharArray())
        assertEquals(ImportWalletUiState.Success, authorized.uiState.value)
        assertTrue(authorized.previousWalletKept)
        assertArrayEquals("the replaced wallet is kept as previous", before, previousFile().readBytes())
        assertEquals(1, unlocked(h).wallet.accountCount)
    }

    // ==== 5. Delete: balance in the warning, reinforced if non-zero, password, never the last ====

    @Test
    fun `delete - the warning says deleted from this phone and shows a zero balance, then the password`() {
        val h = holder(accounts = 2)
        val w = unlocked(h).wallet
        val vm = accountsVm(h, mapOf(w.addressOf(1) to 0L))
        vm.requestDelete(1)
        val warning = vm.delete.value as DeleteFlow.Warning
        assertFalse(warning.reinforced)
        assertEquals(
            listOf(
                "The account Account 2 and its private key will be deleted from this phone.",
                "Without a copy of the key, the funds of this account will be lost.",
                "This account holds 0.00000000 GAEL.",
            ),
            deleteWarningLines(warning),
        )
        vm.confirmDelete(password.toCharArray()) // not before the password step
        assertTrue(vm.delete.value is DeleteFlow.Warning)
        assertEquals(2, unlocked(h).wallet.accountCount)

        vm.continueToPassword()
        val before = walletFile().readBytes()
        vm.confirmDelete("wrong password".toCharArray())
        assertEquals("Wrong password", (vm.delete.value as DeleteFlow.Password).error)
        assertArrayEquals(before, walletFile().readBytes())
        assertEquals(2, unlocked(h).wallet.accountCount)

        vm.confirmDelete(password.toCharArray())
        assertEquals(DeleteFlow.None, vm.delete.value)
        assertEquals(listOf(w.addressOf(0)), unlocked(h).wallet.allAddresses())
    }

    @Test
    fun `delete - a non-zero balance gives the reinforced warning, and the key of THAT account can be shown`() {
        val h = holder(accounts = 3)
        val w = unlocked(h).wallet
        val vm = accountsVm(h, mapOf(w.addressOf(2) to 1_234_567_890L))
        vm.requestDelete(2)
        val warning = vm.delete.value as DeleteFlow.Warning
        assertTrue(warning.reinforced)
        val lines = deleteWarningLines(warning)
        assertTrue(lines[0].contains("will be deleted from this phone"))
        assertEquals("This account holds 12.34567890 GAEL.", lines[2])
        assertEquals("This account still holds funds. Show its private key and keep a copy before you delete it.", lines[3])

        // "Show private key" for account 3 while account 1 is active.
        assertEquals(0, unlocked(h).activeAccount)
        val show = ShowPrivateKeyViewModel(h, QrBitmapEncoder { null }, targetAccount = 2)
        assertEquals("Account 3", show.accountLabel.value)
        show.verifyAndReveal(password.toCharArray())
        val wif = (show.uiState.value as ShowPrivateKeyUiState.Revealed).wif
        assertEquals(w.addressOf(2), GaeliumKeyGenerator.fromWif(wif.toCharArray()).address.toString())
        h.selectAccount(1) // another active account does not hide the named account's key
        assertTrue(show.uiState.value is ShowPrivateKeyUiState.Revealed)
        h.lock() // a lock does
        assertEquals(ShowPrivateKeyUiState.AuthRequired, show.uiState.value)
    }

    @Test
    fun `delete - an unknown balance is reinforced too, and the warning cannot be passed while loading`() = runBlocking {
        val h = holder(accounts = 2)
        val failing = accountsVm(h) // no balance known: the load fails
        failing.requestDelete(1)
        val warning = failing.delete.value as DeleteFlow.Warning
        assertEquals(AccountBalance.Failed, warning.balance)
        assertTrue(warning.reinforced)
        assertEquals("The balance of this account could not be loaded.", deleteWarningLines(warning)[2])

        val gate = io.gaelium.wallet.testutil.LateResultGate<CoinSummary>()
        val slow = AccountsViewModel(h, CoinSummarySource { gate.await() })
        slow.requestDelete(1)
        assertFalse((slow.delete.value as DeleteFlow.Warning).balanceKnown)
        slow.continueToPassword()
        assertTrue("no password step before the balance is shown", slow.delete.value is DeleteFlow.Warning)
        gate.release(CoinSummary(emptyList(), emptyList(), emptyList()))
        assertEquals(AccountBalance.Loaded(0L), (slow.delete.value as DeleteFlow.Warning).balance)
    }

    @Test
    fun `delete - the last account cannot be deleted`() = runBlocking {
        val h = holder(accounts = 1)
        val vm = accountsVm(h, mapOf(unlocked(h).wallet.addressOf(0) to 0L))
        val before = walletFile().readBytes()
        vm.requestDelete(0)
        assertEquals("no delete flow for the last account", DeleteFlow.None, vm.delete.value)
        try {
            h.deleteAccount(0, password.toCharArray())
            fail()
        } catch (e: WalletException.LastAccount) {
            assertEquals("The last account cannot be deleted", e.message)
        }
        assertArrayEquals(before, walletFile().readBytes())
    }

    // ==== 6. From line ====

    @Test
    fun `the From line names the account spent from, with two accounts`() {
        val h = WalletStateHolder(tmp.root, dispatcher, activeAccountStore = store)
        val k1 = testKey("m11b-from-1")
        val k2 = testKey("m11b-from-2")
        runBlocking {
            h.importFromWif(k1.getPrivateKeyAsWiF(params).toCharArray(), "Main", password.toCharArray())
        }
        val single = preparedSend(h, mapOf(unlocked(h).activeAddress to coinsOf(k1, listOf(100_000_000L))))
        assertNull(fromAccountName(single.plan))

        runBlocking { h.addAccountFromWif(k2.getPrivateKeyAsWiF(params).toCharArray(), password.toCharArray(), "Shop") }
        val fromMain = preparedSend(h, mapOf(unlocked(h).activeAddress to coinsOf(k1, listOf(100_000_000L))))
        assertEquals("Main", fromAccountName(fromMain.plan))
        h.selectAccount(1)
        val fromShop = preparedSend(h, mapOf(unlocked(h).activeAddress to coinsOf(k2, listOf(100_000_000L))))
        assertEquals("Shop", fromAccountName(fromShop.plan))
    }

    // ==== rename ====

    @Test
    fun `rename asks for the wallet password and a wrong one changes nothing`() {
        val h = holder(accounts = 2)
        val vm = accountsVm(h)
        vm.startRename(1)
        assertEquals(RenameFlow.Editing(1, "Account 2"), vm.rename.value)
        val before = walletFile().readBytes()
        vm.confirmRename("Holidays", "wrong password".toCharArray())
        assertEquals("Wrong password", (vm.rename.value as RenameFlow.Editing).error)
        assertArrayEquals(before, walletFile().readBytes())
        vm.confirmRename("   ", password.toCharArray())
        assertEquals("Account name cannot be empty", (vm.rename.value as RenameFlow.Editing).error)
        vm.confirmRename("Holidays", password.toCharArray())
        assertEquals(RenameFlow.None, vm.rename.value)
        assertEquals("Holidays", vm.accounts.value[1].name)
    }
}
