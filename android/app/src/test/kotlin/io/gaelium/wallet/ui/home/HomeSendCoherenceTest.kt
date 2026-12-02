package io.gaelium.wallet.ui.home

import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.electrum.ElectrumSubscriptionClient
import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.tls.ServerFingerprint
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.state.bootstrapLegacyDev
import io.gaelium.wallet.tx.Amounts
import io.gaelium.wallet.tx.CoinScanner
import io.gaelium.wallet.tx.HistoryFetcher
import io.gaelium.wallet.tx.HistoryPage
import io.gaelium.wallet.tx.RawTransactionSource
import io.gaelium.wallet.tx.TipHeightSource
import io.gaelium.wallet.tx.TransactionBroadcaster
import io.gaelium.wallet.tx.UtxoSource
import io.gaelium.wallet.ui.common.CoinSummarySource
import io.gaelium.wallet.ui.send.SendViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.bitcoinj.core.Coin
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.core.Transaction
import org.bitcoinj.core.TransactionInput
import org.bitcoinj.core.TransactionOutPoint
import org.bitcoinj.core.Utils
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Home shows the TOTAL, and below it,
 * only if non-zero, "x GAEL pending · y GAEL maturing", with the same
 * categories and the same calculation as Send. Fake server, keys generated
 * on the fly.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeSendCoherenceTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val params = GaeliumMainNetParams.instance
    private val gael = 100_000_000L
    private val tip = 10_000L

    private lateinit var holder: WalletStateHolder
    private lateinit var ourAddress: org.bitcoinj.core.Address
    private val parents = HashMap<String, String>()
    private var listed: List<Utxo> = emptyList()
    private var seed = 1

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        holder = WalletStateHolder(tmp.root, dispatcher)
        holder.bootstrapLegacyDev()
        val wallet = (holder.state.value as WalletState.Unlocked).wallet
        ourAddress = wallet.keyAt(wallet.defaultReceiveIndex).address
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun coin(value: Long, height: Long, coinbase: Boolean = false): Utxo {
        val tx = Transaction(params)
        tx.addInput(
            if (coinbase) {
                TransactionInput(params, tx, byteArrayOf(0x02, seed++.toByte(), 0x01),
                    TransactionOutPoint(params, 0xFFFFFFFFL, Sha256Hash.ZERO_HASH))
            } else {
                TransactionInput(params, tx, ByteArray(0),
                    TransactionOutPoint(params, 0, Sha256Hash.wrap(String.format("%064x", seed++))))
            },
        )
        tx.addOutput(Coin.valueOf(value), ourAddress)
        parents[tx.txId.toString()] = Utils.HEX.encode(tx.bitcoinSerialize())
        return Utxo(tx.txId.toString(), 0, height, value)
    }

    private val utxos = UtxoSource { listed }
    private val tips = TipHeightSource { tip }
    private val raw = RawTransactionSource { parents[it] ?: error("unknown") }

    private fun pool() = ServerPool(
        listOf(ServerFingerprint("stub", 50002, ByteArray(32)))
    )

    private val refusing = object : ConnectionFactory {
        override fun connect(server: ServerFingerprint) = throw java.io.IOException("no network in tests")
    }

    private fun home() = HomeViewModel(
        walletStateHolder = holder,
        electrumClient = ElectrumClient(pool(), refusing, ioDispatcher = dispatcher),
        subscriptionClient = ElectrumSubscriptionClient(
            serverPool = pool(),
            connectionFactory = refusing,
            autoReconnect = false,
            transportFactory = { throw java.io.IOException("noop") },
            ioDispatcher = dispatcher,
        ),
        // The SAME CoinScanner as Send, on the same fake server.
        summarySource = CoinSummarySource { CoinScanner(utxos, tips, raw, params).scan(it) },
        historyFetcher = HistoryFetcher { _, _, _, _ -> HistoryPage(emptyList(), 0) },
    )

    private fun send() = SendViewModel(
        walletStateHolder = holder,
        electrumClient = ElectrumClient(pool(), refusing, ioDispatcher = dispatcher),
        rawTransactionSource = raw,
        utxoSource = utxos,
        tipSource = tips,
        broadcaster = TransactionBroadcaster { error("nothing is sent here") },
    )

    private fun homeSuccess() = home().uiState.value as HomeUiState.Success

    @Test
    fun `no line under the total when everything is available`() {
        listed = listOf(coin(3 * gael, height = 100), coin(2 * gael, height = 200))
        val s = homeSuccess()
        assertEquals(5 * gael, s.totalSats)
        assertNull(s.detailLine)
    }

    @Test
    fun `the line shows pending and maturing, and Home matches Send`() {
        listed = listOf(
            coin(10 * gael, height = 100), // available
            coin(1_250_000_000L, height = 0), // 12.5 GAEL pending (mempool)
            coin(50 * gael, height = tip - 10, coinbase = true), // maturing (11 confirmations)
        )
        val s = homeSuccess()
        val sendState = send().uiState.value

        assertEquals(72_50_000_000L, s.totalSats)
        assertEquals("12.50000000 GAEL pending · 50.00000000 GAEL maturing", s.detailLine)
        // Same numbers as Send.
        assertEquals(sendState.pendingSats, s.pendingSats)
        assertEquals(sendState.maturingSats, s.maturingSats)
        assertEquals(sendState.availableSats + sendState.pendingSats + sendState.maturingSats, s.totalSats)
    }

    @Test
    fun `only one part when the other is zero`() {
        listed = listOf(coin(1 * gael, height = 100), coin(50 * gael, height = tip - 5, coinbase = true))
        assertEquals("50.00000000 GAEL maturing", homeSuccess().detailLine)

        listed = listOf(coin(1 * gael, height = 100), coin(2 * gael, height = 0))
        assertEquals("2.00000000 GAEL pending", homeSuccess().detailLine)
    }

    @Test
    fun `the words are those of the Send screen, and large amounts use the same formatter`() {
        assertNull(pendingMaturingLine(0, 0))
        assertEquals("1 000.00 GAEL pending", pendingMaturingLine(1_000 * gael, 0)!!.replace(' ', ' '))
    }

    @Test
    fun `an overflowing balance shows a clear error on Home, not a wrong total`() {
        // Announced by the server only (old coins: no parent is read to sort them).
        val half = Long.MAX_VALUE / 2 + 1
        listed = listOf(Utxo("1".repeat(64), 0, 100, half), Utxo("2".repeat(64), 0, 100, half))
        assertEquals(HomeUiState.Error(Amounts.DISPLAY_MESSAGE), home().uiState.value)
    }
}
