package io.gaelium.wallet.notify

import io.gaelium.wallet.electrum.AppNetwork
import io.gaelium.wallet.electrum.ClientTransport
import io.gaelium.wallet.electrum.SocketClientTransport
import io.gaelium.wallet.network.tls.ServerFingerprint
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLSocket

/**
 * Payment notifications: the pass logic against the REAL public servers,
 * read only, on the public Treasury address, through the application's
 * pinned TLS path. No key, no signature, no broadcast: the only calls are
 * scripthash.subscribe, scripthash.get_history and transaction.get.
 *
 * Opt-in like the other integration tests: GAELIUM_ELECTRUM_IT=1.
 */
class PaymentWatchLiveTest {

    @get:Rule val tmp = TemporaryFolder()

    @Before
    fun requireOptIn() {
        assumeTrue(
            "ElectrumX integration tests skipped: set GAELIUM_ELECTRUM_IT=1 to run them",
            System.getenv("GAELIUM_ELECTRUM_IT") == "1",
        )
    }

    private val treasury = "GYJTXKSe2b5eVgY9xQZdXBR83xHpXtMrnj"

    /** Counts the JSON bytes written and read; the TLS handshake size is measured apart. */
    private class Counting(private val inner: ClientTransport, val written: AtomicLong, val read: AtomicLong) : ClientTransport {
        override fun connect(host: String, port: Int, connectTimeoutMs: Int) = inner.connect(host, port, connectTimeoutMs)
        override fun writeLine(line: String) {
            written.addAndGet(line.toByteArray().size + 1L)
            inner.writeLine(line)
        }
        override fun readLine(): String? = inner.readLine()?.also { read.addAndGet(it.toByteArray().size + 1L) }
        override fun close() = inner.close()
    }

    private val written = AtomicLong()
    private val read = AtomicLong()
    private var certificateBytes = 0L

    private fun countingTransport(server: ServerFingerprint): ClientTransport {
        val socket = AppNetwork.connectionFactory().connect(server)
        (socket as? SSLSocket)?.session?.peerCertificates?.let { chain -> certificateBytes = chain.sumOf { it.encoded.size.toLong() } }
        return Counting(SocketClientTransport(socket), written, read)
    }

    @Test
    fun `a pass on the Treasury address with a starting point gives zero notifications`() = runBlocking {
        val store = PaymentWatchStore(tmp.root)
        store.enable(listOf(AccountRef(treasury, "Treasury")))
        val notifier = RecordingNotifier()

        val session = ElectrumWatchSession.open(transportFactory = ::countingTransport)
        assertNotNull("no pinned server answered", session)
        session!!.use {
            written.set(0); read.set(0)
            val start = PaymentChecker(store, it, notifier).runPass()
            println("[live] starting point: report=$start, sent=${written.get()} B, received=${read.get()} B")
            assertEquals(0, start.notified)
            assertEquals(0, start.failed)
            val entry = store.accounts().single()
            println("[live] floor=${entry.floor}, mempool seen=${entry.seen.size}, status=${entry.status?.take(12)}...")
            assertTrue(entry.floor > 0)

            written.set(0); read.set(0)
            val next = PaymentChecker(store, it, notifier).runPass()
            println("[live] next pass, 1 account: report=$next, sent=${written.get()} B, received=${read.get()} B")
            assertEquals(0, next.notified)
            assertEquals(0, next.failed)
            assertTrue(notifier.shown.isEmpty())
            val oneAccountSent = written.get()
            val oneAccountRead = read.get()
            println("[live] per account and quiet pass: ${oneAccountSent + oneAccountRead} B of JSON; 20 accounts = 20 x that = ${20 * (oneAccountSent + oneAccountRead)} B, on one connection")
            println("[live] server certificate chain of the TLS handshake: $certificateBytes B (one handshake per pass)")

            // The parent check on real data: a Treasury transaction fetched and its txid recomputed.
            val txid = it.history(io.gaelium.wallet.util.ScriptHashUtil.addressToScriptHash(treasury, io.gaelium.wallet.network.GaeliumMainNetParams.instance)).first().tx_hash
            val tx = PaymentChecker(store, it, notifier).verifiedTransaction(txid)
            println("[live] verified $txid: recomputed ${tx.txId}")
            assertEquals(txid, tx.txId.toString())
        }
        assertTrue(notifier.shown.isEmpty())
    }
}
