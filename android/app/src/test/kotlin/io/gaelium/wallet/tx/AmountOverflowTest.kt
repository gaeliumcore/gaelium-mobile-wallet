package io.gaelium.wallet.tx

import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.electrum.ElectrumSubscriptionClient
import io.gaelium.wallet.electrum.MockClientTransport
import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.tls.ServerFingerprint
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.state.bootstrapLegacyDev
import io.gaelium.wallet.ui.send.SendUiState
import io.gaelium.wallet.ui.send.SendViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Amounts from a server near Long.MAX_VALUE give a clear
 * error, never a wrong value and never a crash.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AmountOverflowTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val params = GaeliumMainNetParams.instance
    private val half = Long.MAX_VALUE / 2 + 1 // two of these overflow

    private lateinit var holder: WalletStateHolder
    private var listed: List<Utxo> = emptyList()
    private var broadcasts = 0

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        holder = WalletStateHolder(tmp.root, dispatcher)
        holder.bootstrapLegacyDev()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun txid(n: Int) = String.format("%064x", n)

    /** Old coins (10 000 confirmations): no parent is fetched to sort them. */
    private fun oldCoin(n: Int, value: Long) = Utxo(txid(n), 0, 100, value)

    private val noParents = RawTransactionSource { fail("no parent may be fetched"); "" }

    private fun scanner() = CoinScanner(UtxoSource { listed }, TipHeightSource { 10_100L }, noParents, params)

    private fun expectInconsistent(block: () -> Unit) {
        try {
            block()
            fail("expected InconsistentServerDataException")
        } catch (e: InconsistentServerDataException) {
            assertTrue(e.detail, e.detail.startsWith("amount out of range") || e.detail.startsWith("non-positive"))
        }
    }

    // ---- the helpers ----

    @Test
    fun `addition, subtraction and sums near Long_MAX_VALUE are refused`() {
        expectInconsistent { Amounts.add(Long.MAX_VALUE, 1) }
        expectInconsistent { Amounts.subtract(Long.MIN_VALUE, 1) }
        expectInconsistent { Amounts.sum(listOf(half, half)) }
        assertEquals(Long.MAX_VALUE, Amounts.add(Long.MAX_VALUE - 1, 1))
    }

    @Test
    fun `a server GAEL amount is read exactly, and never saturated`() {
        // Exact from the JSON text (an earlier version kept the double formula).
        listOf("5.0" to 500_000_000L, "3" to 300_000_000L, "2.999" to 299_900_000L,
            "0.29" to 29_000_000L, "1e-8" to 1L, "21000000.0" to 2_100_000_000_000_000L).forEach { (text, sats) ->
            assertEquals(text, sats, Amounts.serverGaelToSats(text))
        }
        // Never a wrong value: refused instead of saturated or rounded.
        expectInconsistent { Amounts.serverGaelToSats("1e300") }
        expectInconsistent { Amounts.serverGaelToSats("9.3e10") }
        expectInconsistent { Amounts.serverGaelToSats("Infinity") }
        expectInconsistent { Amounts.serverGaelToSats("NaN") }
        expectInconsistent { Amounts.serverGaelToSats("-1") }
        expectInconsistent { Amounts.serverGaelToSats("0.000000001") }
    }

    // ---- a balance ----

    @Test
    fun `a balance whose coins add up beyond Long_MAX_VALUE is an error, not a wrong total`() {
        listed = listOf(oldCoin(1, half), oldCoin(2, half))
        expectInconsistent { runBlocking { scanner().scan("unused") } }
    }

    @Test
    fun `a coin announced with a negative value is refused`() {
        listed = listOf(oldCoin(1, 5), oldCoin(2, -3))
        expectInconsistent { runBlocking { scanner().scan("unused") } }
    }

    @Test
    fun `the Send screen says the data is inconsistent instead of showing a wrong balance`() {
        listed = listOf(oldCoin(1, half), oldCoin(2, half))
        val vm = viewModel()
        assertEquals(Amounts.DISPLAY_MESSAGE, vm.uiState.value.balanceError)
        assertEquals(0L, vm.uiState.value.availableSats)
    }

    // ---- a coin list ----

    @Test
    fun `selection and Max on coins near Long_MAX_VALUE never wrap around`() {
        val huge = listOf(oldCoin(1, Long.MAX_VALUE - 10))
        // amount + fee does not fit: refused, not "selected".
        expectInconsistent { CoinSelector.selectForAmount(huge, Long.MAX_VALUE - 20) }
        val max = CoinSelector.selectMax(huge)!!
        assertEquals(Long.MAX_VALUE - 10 - CoinSelector.modelFee(1, 2), max.amountSats)
    }

    @Test
    fun `a payment of an amount near Long_MAX_VALUE is refused with the clear message, nothing sent`() {
        listed = listOf(oldCoin(1, Long.MAX_VALUE - 10))
        val vm = viewModel()
        assertEquals(Long.MAX_VALUE - 10, vm.uiState.value.availableSats)
        vm.onRecipientChange(GaeliumKeyGenerator.generate(params).address.toString())
        vm.onAmountChange(SendViewModel.satsToPlainGael(Long.MAX_VALUE - 20))
        assertTrue(vm.uiState.value.canContinue)
        vm.onContinueClicked()
        assertEquals(
            SendUiState.Confirmation.Refused(InconsistentServerDataException.USER_MESSAGE),
            vm.uiState.value.confirmation,
        )
        assertEquals(0, broadcasts)
    }

    @Test
    fun `the builder totals are checked before TransactionBuilder runs`() {
        expectInconsistent {
            checkBuilderTotals(listOf(VerifiedUtxo(txid(1), 0, half), VerifiedUtxo(txid(2), 0, half)), 1_000)
        }
        expectInconsistent { checkBuilderTotals(listOf(VerifiedUtxo(txid(1), 0, 10)), Long.MAX_VALUE - 1) }
    }

    @Test
    fun `the fee policy decides exactly for a huge amount`() {
        // Before: amount * 10 wrapped negative and a 0.5 GAEL fee on an
        // enormous amount was flagged "High fee: 0 %".
        assertEquals(FeePolicy.Decision.Ok, FeePolicy.evaluate(50_000_000, Long.MAX_VALUE))
        assertEquals(FeePolicy.Decision.Refused, FeePolicy.evaluate(FeePolicy.MAX_FEE_SATS + 1, Long.MAX_VALUE))
    }

    // ---- a history ----

    @Test
    fun `a history whose outputs overflow is an error, not a wrong amount`() = runBlocking {
        val ours = "GaK1B2C3D4E5F6G7H8I9J0"
        val tx = "a".repeat(64)
        // 5e10 GAEL = 5e18 sats per output: two of them (1e19) overflow a Long.
        val verbose = """{"txid":"$tx","vin":[{"txid":"${"c".repeat(64)}","vout":0,"scriptSig":{"asm":"sig 02ab","hex":"00"}}],
            "vout":[{"value":5.0e10,"n":0,"scriptPubKey":{"addresses":["$ours"]}},
                    {"value":5.0e10,"n":1,"scriptPubKey":{"addresses":["$ours"]}}],
            "confirmations":5,"time":1700000000}""".replace("\n", " ")
        val transport = MockClientTransport()
        transport.onRequest { obj ->
            val id = obj["id"]!!.jsonPrimitive.content
            when (obj["method"]!!.jsonPrimitive.content) {
                "blockchain.scripthash.get_history" -> """{"jsonrpc":"2.0","id":$id,"result":[{"tx_hash":"$tx","height":100}]}"""
                "blockchain.transaction.get" ->
                    if (obj["params"]!!.jsonArray[0].jsonPrimitive.content == tx) """{"jsonrpc":"2.0","id":$id,"result":$verbose}""" else null
                else -> null
            }
        }
        val client = ElectrumSubscriptionClient(
            serverPool = pool(),
            connectionFactory = refusingFactory,
            requestTimeoutMs = 5000,
            autoReconnect = false,
            transportFactory = { transport },
        )
        client.start(this)
        client.connected.first { it }
        try {
            TransactionHistoryService(client).fetchHistory("x".repeat(64), ours, 10, 0)
            fail("expected InconsistentServerDataException")
        } catch (e: InconsistentServerDataException) {
            assertTrue(e.detail, e.detail.startsWith("amount out of range"))
        } finally {
            client.disconnect()
        }
    }

    // ---- harness ----

    private fun pool() = ServerPool(
        listOf(ServerFingerprint("stub", 50002, ByteArray(32)))
    )

    private val refusingFactory = object : ConnectionFactory {
        override fun connect(server: ServerFingerprint) = throw java.io.IOException("no network in tests")
    }

    private fun viewModel(): SendViewModel {
        check(holder.state.value is WalletState.Unlocked)
        return SendViewModel(
            walletStateHolder = holder,
            electrumClient = ElectrumClient(pool(), refusingFactory, ioDispatcher = dispatcher),
            rawTransactionSource = noParents,
            utxoSource = UtxoSource { listed },
            tipSource = TipHeightSource { 10_100L },
            broadcaster = TransactionBroadcaster { broadcasts++; "fake-txid" },
        )
    }
}
