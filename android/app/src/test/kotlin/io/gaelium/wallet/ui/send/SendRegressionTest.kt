package io.gaelium.wallet.ui.send

import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.tls.ServerFingerprint
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.tx.RawTransactionSource
import io.gaelium.wallet.tx.TipHeightSource
import io.gaelium.wallet.tx.TransactionBroadcaster
import io.gaelium.wallet.tx.UtxoSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Non-regression: with a single account, a send builds EXACTLY
 * the transaction it built before accounts (ECDSA signatures are deterministic,
 * RFC 6979). The reference hex was produced by this same file run on the
 * version before the accounts. Test keys derived from public strings:
 * not real keys, never funded.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SendRegressionTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val params = GaeliumMainNetParams.instance

    private fun testKey(label: String) = ECKey.fromPrivate(Sha256Hash.hash(label.toByteArray()))
    private val ours = testKey("m11a-regression-account-1")
    private val them = testKey("m11a-regression-recipient")
    private val parents = HashMap<String, String>()

    @Before
    fun setup() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun coins(values: List<Long>): List<Utxo> {
        val tx = Transaction(params)
        tx.addInput(TransactionInput(params, tx, ByteArray(0), TransactionOutPoint(params, 0, Sha256Hash.wrap("11".repeat(32)))))
        val to = org.bitcoinj.core.Address.fromKey(params, ours, Script.ScriptType.P2PKH)
        values.forEach { tx.addOutput(Coin.valueOf(it), to) }
        parents[tx.txId.toString()] = Utils.HEX.encode(tx.bitcoinSerialize())
        return values.indices.map { Utxo(tx.txId.toString(), it, 100, values[it]) }
    }

    private fun refusing() = object : ConnectionFactory {
        override fun connect(server: ServerFingerprint) = throw java.io.IOException("no network in tests")
    }

    @Test
    fun `a single-account send is byte for byte the transaction of before accounts`() {
        val holder = WalletStateHolder(tmp.root, dispatcher)
        runBlocking {
            holder.importFromWif(ours.getPrivateKeyAsWiF(params).toCharArray(), "Main", "regression pw".toCharArray())
        }
        val listed = coins(listOf(300_000_000L, 120_000_000L, 50_000_000L))
        val vm = SendViewModel(
            walletStateHolder = holder,
            electrumClient = ElectrumClient(ServerPool(listOf(ServerFingerprint("stub", 50002, ByteArray(32)))), refusing()),
            rawTransactionSource = RawTransactionSource { parents.getValue(it) },
            utxoSource = UtxoSource { listed },
            tipSource = TipHeightSource { 10_000L },
            broadcaster = TransactionBroadcaster { "unused" },
        )
        vm.onRecipientChange(org.bitcoinj.core.Address.fromKey(params, them, Script.ScriptType.P2PKH).toString())
        vm.onAmountChange("3.5")
        vm.onContinueClicked()
        val plan = (vm.uiState.value.confirmation as SendUiState.Confirmation.Ready).plan
        println("[m11a] regression hex=${plan.hex}")
        assertEquals(EXPECTED_HEX, plan.hex)
    }

    private companion object {
        const val EXPECTED_HEX = "0100000002ba16fc2ba72fb2c23601f2c92a61c7283112cb640074a9a97036b48223bdbd6a000000006b48304502210095986bc9a1e03e0a4367b8486355407c3e79c0a06b9754516a86a073394ebaaf022019bcba87abff55b3ffc4f14596e4426f5dcbbc28bbd4975232f2c8d11c0e9cc901210363b631037da49ab6db3729c8f7dad87c9a6fb5dfea338ade283c9831e15157cfffffffffba16fc2ba72fb2c23601f2c92a61c7283112cb640074a9a97036b48223bdbd6a010000006a473044022048a9566c61e080e7b322c895922d14bb8d240f948aa87213eb2175f0ada554aa0220107fcf52d54c6e34103066ad0bb9912023cdd728bd2bf412cf99bdfd5b10c1d901210363b631037da49ab6db3729c8f7dad87c9a6fb5dfea338ade283c9831e15157cfffffffff028093dc14000000001976a9149b67273afc84d6250125854c5b4aa84e9cd0422388ac90682604000000001976a9141b71d33c700a6e3cd151d1fbd49a0fa0f35969ce88ac00000000"
    }
}
