package io.gaelium.wallet.ui.accounts

import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.electrum.ElectrumSubscriptionClient
import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.tls.ServerFingerprint
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.tx.CoinSummary
import io.gaelium.wallet.tx.HistoryFetcher
import io.gaelium.wallet.tx.HistoryPage
import io.gaelium.wallet.tx.RawTransactionSource
import io.gaelium.wallet.tx.TipHeightSource
import io.gaelium.wallet.tx.TransactionBroadcaster
import io.gaelium.wallet.tx.UtxoSource
import io.gaelium.wallet.ui.common.CoinSummarySource
import io.gaelium.wallet.ui.home.HomeViewModel
import io.gaelium.wallet.ui.send.SendUiState
import io.gaelium.wallet.ui.send.SendViewModel
import io.gaelium.wallet.ui.showkey.QrBitmapEncoder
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest

/**
 * With a SINGLE account, the states of the existing
 * ViewModels (Home, Send up to the confirmation, Show private key) are
 * exactly those of before the accounts screens. This file uses only APIs that existed before
 * the accounts; the reference digest was produced by this same file run on
 * that version. Only a SHA-256 of the states is kept, so no
 * key text is written in the repository. Test keys derived from public
 * strings: not real keys, never funded.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SingleAccountStatesTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val params = GaeliumMainNetParams.instance
    private val password = "single account pw"

    private fun testKey(label: String) = ECKey.fromPrivate(Sha256Hash.hash(label.toByteArray()))
    private val ours = testKey("m11b-single-account-1")
    private val them = testKey("m11b-single-account-recipient")
    private val parents = HashMap<String, String>()

    @Before
    fun setup() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun address(key: ECKey) = Address.fromKey(params, key, Script.ScriptType.P2PKH)

    private fun coins(values: List<Long>): List<Utxo> {
        val tx = Transaction(params)
        tx.addInput(TransactionInput(params, tx, ByteArray(0), TransactionOutPoint(params, 0, Sha256Hash.wrap("22".repeat(32)))))
        values.forEach { tx.addOutput(Coin.valueOf(it), address(ours)) }
        parents[tx.txId.toString()] = Utils.HEX.encode(tx.bitcoinSerialize())
        return values.indices.map { Utxo(tx.txId.toString(), it, 100, values[it]) }
    }

    private fun pool() = ServerPool(listOf(ServerFingerprint("stub", 50002, ByteArray(32))))
    private val refusing = object : ConnectionFactory {
        override fun connect(server: ServerFingerprint) = throw java.io.IOException("no network in tests")
    }

    /** Every state of the existing ViewModels, one per line, for one account. */
    private fun singleAccountStates(): List<String> {
        val holder = WalletStateHolder(tmp.root, dispatcher)
        runBlocking {
            holder.importFromWif(ours.getPrivateKeyAsWiF(params).toCharArray(), "Main", password.toCharArray())
        }
        val listed = coins(listOf(200_000_000L, 70_000_000L))
        val lines = mutableListOf<String>()

        val home = HomeViewModel(
            walletStateHolder = holder,
            electrumClient = ElectrumClient(pool(), refusing, ioDispatcher = dispatcher),
            subscriptionClient = ElectrumSubscriptionClient(
                serverPool = pool(), connectionFactory = refusing, autoReconnect = false,
                transportFactory = { throw java.io.IOException("noop") }, ioDispatcher = dispatcher,
            ),
            summarySource = CoinSummarySource { CoinSummary(listed, emptyList(), emptyList()) },
            historyFetcher = HistoryFetcher { _, _, _, _ -> HistoryPage(emptyList(), 0) },
        )
        lines += "home=${home.uiState.value}"
        lines += "homeTxs=${home.recentTxs.value}"

        val send = SendViewModel(
            walletStateHolder = holder,
            electrumClient = ElectrumClient(pool(), refusing),
            rawTransactionSource = RawTransactionSource { parents.getValue(it) },
            utxoSource = UtxoSource { listed },
            tipSource = TipHeightSource { 10_000L },
            broadcaster = TransactionBroadcaster { "unused" },
        )
        send.onRecipientChange(address(them).toString())
        send.onAmountChange("1.25")
        send.onContinueClicked()
        val state = send.uiState.value
        val ready = state.confirmation as SendUiState.Confirmation.Ready
        lines += "send=${state.copy(confirmation = SendUiState.Confirmation.None)}"
        lines += "plan=${ready.plan.hex} ${ready.plan.amountSats} ${ready.plan.feeSats} " +
            "${ready.plan.totalDebitSats} ${ready.plan.inputCount} ${ready.plan.recipient} ${ready.warning}"

        val showKey = ShowPrivateKeyViewModel(holder, QrBitmapEncoder { null })
        lines += "showKeyBefore=${showKey.uiState.value}"
        showKey.verifyAndReveal(password.toCharArray())
        lines += "showKeyAfter=${showKey.uiState.value}"
        return lines
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    @Test
    fun `with one account the states of Home, Send and Show private key are those of before accounts`() {
        val lines = singleAccountStates()
        // Printed without the key line (Show private key reveals the test key).
        lines.filterNot { it.startsWith("showKeyAfter") }.forEach { println("[m11b] $it") }
        assertTrue("the key was revealed", lines.last().startsWith("showKeyAfter=Revealed("))
        val digest = sha256(lines.joinToString("\n"))
        println("[m11b] single-account states sha256=$digest (${lines.size} lines)")
        assertEquals(EXPECTED_SHA256, digest)
    }

    private companion object {
        const val EXPECTED_SHA256 = "201cca1ef261e5b8e7a3b88ec69f14e4cadebb1789b5080b43e3c2cf652f62d7"
    }
}
