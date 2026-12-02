package io.gaelium.wallet.state

import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.electrum.ElectrumSubscriptionClient
import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.tls.ServerFingerprint
import io.gaelium.wallet.testutil.LateResultGate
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
import io.gaelium.wallet.ui.send.SendUiState
import io.gaelium.wallet.ui.send.SendViewModel
import io.gaelium.wallet.ui.showkey.QrBitmapEncoder
import io.gaelium.wallet.ui.showkey.ShowPrivateKeyUiState
import io.gaelium.wallet.ui.showkey.ShowPrivateKeyViewModel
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Everything follows the ACTIVE account; its index is kept
 * between launches; changing it is a lock for the loads in flight.
 * Keys generated on the fly, fake server: nothing leaves the machine.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ActiveAccountTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val params = GaeliumMainNetParams.instance
    private val password = "active account pw"
    private val store = ActiveAccountStore.InMemory()

    @Before
    fun setup() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** A wallet with [accounts] accounts, unlocked. */
    private fun holder(accounts: Int = 3): WalletStateHolder = runBlocking {
        val h = WalletStateHolder(tmp.root, dispatcher, activeAccountStore = store)
        h.createNew("Main", password.toCharArray())
        repeat(accounts - 1) { h.addAccount(password.toCharArray()) }
        h
    }

    private fun unlocked(h: WalletStateHolder) = h.state.value as WalletState.Unlocked

    // ---- 5. remembered by index ----

    @Test
    fun `the active account is remembered by index and restored at unlock`() = runBlocking {
        val h = holder()
        h.selectAccount(2)
        assertEquals(2, store.load())
        h.lock()
        val again = WalletStateHolder(tmp.root, dispatcher, activeAccountStore = store) // a new launch
        again.unlock(password.toCharArray())
        assertEquals(2, unlocked(again).activeAccount)
        assertEquals(unlocked(again).wallet.addressOf(2), unlocked(again).activeAddress)
    }

    @Test
    fun `an index out of range falls back to account 1`() = runBlocking {
        holder(accounts = 2).lock()
        store.save(7) // e.g. the file was replaced by one with fewer accounts
        val again = WalletStateHolder(tmp.root, dispatcher, activeAccountStore = store)
        again.unlock(password.toCharArray())
        assertEquals(0, unlocked(again).activeAccount)
        assertEquals(0, store.load())
        store.save(-3)
        again.lock()
        again.unlock(password.toCharArray())
        assertEquals(0, unlocked(again).activeAccount)
    }

    @Test
    fun `deleting an account keeps the same active account, or falls back to account 1`() = runBlocking {
        val h = holder(accounts = 3)
        h.selectAccount(2)
        val active = unlocked(h).activeAddress
        h.deleteAccount(0, password.toCharArray())
        assertEquals(1, unlocked(h).activeAccount)
        assertEquals(active, unlocked(h).activeAddress) // same account, index shifted
        h.deleteAccount(1, password.toCharArray())
        assertEquals(0, unlocked(h).activeAccount)
    }

    // ---- 7. changing account during a load ----

    @Test
    fun `a result for the former account never appears after a switch`() {
        val h = holder(accounts = 2)
        val gates = listOf(LateResultGate<CoinSummary>(), LateResultGate<CoinSummary>())
        val asked = mutableListOf<String>()
        val vm = HomeViewModel(
            walletStateHolder = h,
            electrumClient = ElectrumClient(pool(), refusing, ioDispatcher = dispatcher),
            subscriptionClient = ElectrumSubscriptionClient(
                serverPool = pool(), connectionFactory = refusing, autoReconnect = false,
                transportFactory = { throw java.io.IOException("noop") }, ioDispatcher = dispatcher,
            ),
            summarySource = CoinSummarySource { address ->
                asked += address
                gates[unlocked(h).wallet.allAddresses().indexOf(address)].await()
            },
            historyFetcher = HistoryFetcher { _, _, _, _ -> HistoryPage(emptyList(), 0) },
        )
        val first = unlocked(h).wallet.addressOf(0)
        assertTrue("account 1 is loading", gates[0].callers > 0)

        h.selectAccount(1)
        assertTrue("the switch cancels the loads of account 1", gates[0].allCallersCancelled())
        gates[0].release(summary(111))
        assertTrue(gates[0].delivered > 0)
        assertTrue("never the balance of account 1: ${vm.uiState.value}",
            (vm.uiState.value as? HomeUiState.Success)?.totalSats != 111L)

        gates[1].release(summary(222))
        val shown = vm.uiState.value as HomeUiState.Success
        assertEquals(222L, shown.totalSats)
        assertEquals(unlocked(h).wallet.addressOf(1), shown.address)
        assertNotEquals(first, shown.address)
        assertTrue(asked.contains(unlocked(h).wallet.addressOf(1)))
    }

    @Test
    fun `the key shown is the active account's, and a switch hides it`() = runBlocking {
        val h = holder(accounts = 2)
        h.selectAccount(1)
        val expected = unlocked(h).wallet.keyAt(1).privateKeyWif
        val show = ShowPrivateKeyViewModel(h, QrBitmapEncoder { null })
        show.verifyAndReveal(password.toCharArray())
        assertEquals(expected, (show.uiState.value as ShowPrivateKeyUiState.Revealed).wif)
        h.selectAccount(0)
        assertEquals(ShowPrivateKeyUiState.AuthRequired, show.uiState.value)
    }

    // ---- 8. send from account 2 ----

    private val parents = HashMap<String, String>()

    private fun coinsTo(address: String, vararg values: Long, seed: Int): List<Utxo> {
        val tx = Transaction(params)
        tx.addInput(TransactionInput(params, tx, ByteArray(0), TransactionOutPoint(params, 0, Sha256Hash.wrap(String.format("%064x", seed)))))
        values.forEach { tx.addOutput(Coin.valueOf(it), Address.fromString(params, address)) }
        parents[tx.txId.toString()] = Utils.HEX.encode(tx.bitcoinSerialize())
        return values.indices.map { Utxo(tx.txId.toString(), it, 100, values[it]) }
    }

    @Test
    fun `a send from account 2 spends its coins, returns the change to it and signs with its key`() = runBlocking {
        val h = holder(accounts = 2)
        val wallet = unlocked(h).wallet
        val a1 = wallet.addressOf(0)
        val a2 = wallet.addressOf(1)
        val byAddress = mapOf(
            a1 to coinsTo(a1, 900_000_000L, seed = 1),
            a2 to coinsTo(a2, 500_000_000L, seed = 2),
        )
        h.selectAccount(1)
        val vm = SendViewModel(
            walletStateHolder = h,
            electrumClient = ElectrumClient(pool(), refusing, ioDispatcher = dispatcher),
            rawTransactionSource = RawTransactionSource { parents.getValue(it) },
            utxoSource = UtxoSource { byAddress.getValue(it) },
            tipSource = TipHeightSource { 10_000L },
            broadcaster = TransactionBroadcaster { "unused" },
        )
        assertEquals(500_000_000L, vm.uiState.value.availableSats) // account 2 only
        val them = Address.fromKey(params, ECKey(), Script.ScriptType.P2PKH).toString()
        vm.onRecipientChange(them)
        vm.onAmountChange("2")
        vm.onContinueClicked()
        val plan = (vm.uiState.value.confirmation as SendUiState.Confirmation.Ready).plan
        val tx = plan.transaction
        val account2Coin = byAddress.getValue(a2).single()
        assertEquals(account2Coin.tx_hash, tx.inputs.single().outpoint.hash.toString())
        val change = tx.outputs.single { it.scriptPubKey.getToAddress(params).toString() != them }
        assertEquals(a2, change.scriptPubKey.getToAddress(params).toString())
        val signer = ECKey.fromPublicOnly(tx.inputs.single().scriptSig.chunks.last().data)
        assertEquals(a2, Address.fromKey(params, signer, Script.ScriptType.P2PKH).toString())
        assertEquals(1, plan.account)

        // Switching account voids the plan: Confirm sends nothing.
        h.selectAccount(0)
        vm.onConfirmClicked()
        assertEquals(SendUiState.BroadcastState.Idle, vm.uiState.value.broadcastState)
    }

    // ---- harness ----

    private fun summary(total: Long) = CoinSummary(
        spendable = listOf(Utxo("1".repeat(64), 0, 100, total)), pending = emptyList(), maturing = emptyList(),
    )

    private fun pool() = ServerPool(listOf(ServerFingerprint("stub", 50002, ByteArray(32))))

    private val refusing = object : ConnectionFactory {
        override fun connect(server: ServerFingerprint) = throw java.io.IOException("no network in tests")
    }
}
