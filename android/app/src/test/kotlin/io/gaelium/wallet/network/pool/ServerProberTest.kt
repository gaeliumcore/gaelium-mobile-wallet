package io.gaelium.wallet.network.pool

import io.gaelium.wallet.electrum.AppNetwork
import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.electrum.ElectrumException
import io.gaelium.wallet.network.tls.ServerFingerprint
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * The servers are measured in parallel at launch; the fastest
 * becomes primary, backups follow the speed order, a silent server is left
 * out, and three silent servers leave the usual failover unchanged.
 * Fake servers on the loopback, real sockets.
 */
class ServerProberTest {

    private val listeners = ArrayList<ServerSocket>()

    @After
    fun close() {
        listeners.forEach { runCatching { it.close() } }
    }

    /**
     * A fake ElectrumX: answers server.version after [delayMs], or never if
     * null. With [barrier], it first waits until every server of the test
     * has received its request (at most 5 s).
     */
    private fun fakeServer(delayMs: Long?, barrier: java.util.concurrent.CountDownLatch? = null): Int {
        val listener = ServerSocket(0, 10, InetAddress.getLoopbackAddress()).also { listeners += it }
        Thread {
            while (!listener.isClosed) {
                val s = try { listener.accept() } catch (_: IOException) { break }
                Thread {
                    try {
                        s.use {
                            val input = it.getInputStream()
                            val line = StringBuilder()
                            while (true) {
                                val c = input.read()
                                if (c == -1 || c == '\n'.code) break
                                line.append(c.toChar())
                            }
                            val id = Regex("\"id\":(\\d+)").find(line)?.groupValues?.get(1) ?: "0"
                            barrier?.countDown()
                            barrier?.await(5, java.util.concurrent.TimeUnit.SECONDS)
                            if (delayMs == null) {
                                Thread.sleep(10_000) // silent
                            } else {
                                Thread.sleep(delayMs)
                                it.getOutputStream().write(
                                    "{\"jsonrpc\":\"2.0\",\"id\":$id,\"result\":[\"ElectrumX 1.16\",\"1.4\"]}\n".toByteArray(),
                                )
                                it.getOutputStream().flush()
                            }
                        }
                    } catch (_: Exception) {
                    }
                }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
        return listener.localPort
    }

    private fun servers(vararg ports: Int) =
        ports.mapIndexed { i, port -> ServerFingerprint("server$i", port, ByteArray(32) { i.toByte() }) }

    /** Connects to the loopback port of the fingerprint (no TLS for the fakes). */
    private val loopback = object : ConnectionFactory {
        override fun connect(server: ServerFingerprint): Socket =
            Socket(InetAddress.getLoopbackAddress(), server.port)
    }

    @Test
    fun `the fastest is chosen and the backups follow the speed order`() = runBlocking {
        // Parallelism proved without a clock (the first version asserted
        // "< 600 ms", which a heavily loaded machine exceeded once): no
        // server answers before ALL THREE requests have arrived, so a
        // sequential probe would wait on the first server until its timeout
        // and leave everything out.
        val barrier = java.util.concurrent.CountDownLatch(3)
        val list = servers(fakeServer(1_200, barrier), fakeServer(50, barrier), fakeServer(600, barrier))
        val prober = ServerProber(list, loopback, timeoutMs = 4_000)
        val started = System.nanoTime()
        val probes = prober.probe()
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        println("[server-probe] probes: ${probes.map { "${it.server.host}=${it.latencyMs}" }} in $elapsedMs ms")
        assertTrue("every server answered: $probes", probes.all { it.latencyMs != null })
        assertEquals(0L, barrier.count)
        assertEquals(listOf(1, 2, 0), prober.ranking(probes))

        val pool = ServerPool(list)
        pool.applyRanking(prober.ranking(probes))
        assertEquals(list[1], pool.currentServer())
        assertEquals(list[2], pool.markFailure())
        assertEquals(list[0], pool.markFailure())
    }

    @Test
    fun `a silent server is left out and comes last`() = runBlocking {
        val list = servers(fakeServer(null), fakeServer(100), fakeServer(20))
        val prober = ServerProber(list, loopback, timeoutMs = 800)
        val probes = prober.probe()
        assertNull(probes[0].latencyMs)
        assertEquals(listOf(2, 1), prober.ranking(probes))
        val pool = ServerPool(list)
        pool.applyRanking(prober.ranking(probes))
        assertEquals(listOf(list[2], list[1], list[0]), pool.sessionOrder())
    }

    @Test
    fun `three silent servers give the current failover behaviour`() = runBlocking {
        val list = servers(fakeServer(null), fakeServer(null), fakeServer(null))
        val prober = ServerProber(list, loopback, timeoutMs = 500)
        val probes = prober.probe()
        assertTrue(probes.all { it.latencyMs == null })
        val pool = ServerPool(list)
        pool.applyRanking(prober.ranking(probes))
        assertEquals(list, pool.sessionOrder())

        // And the client fails over through them as before, then gives up.
        val refusing = object : ConnectionFactory {
            val tried = ArrayList<String>()
            override fun connect(server: ServerFingerprint): Socket {
                tried += server.host
                throw IOException("down")
            }
        }
        try {
            ElectrumClient(pool, refusing).call("server.version", JsonArray(emptyList()))
            fail("all down")
        } catch (_: ElectrumException.NetworkError) {
        }
        assertEquals(listOf("server0", "server0", "server1", "server1", "server2", "server2"), refusing.tried)
    }

    @Test
    fun `a server that answers something else is left out`() = runBlocking {
        val listener = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).also { listeners += it }
        Thread {
            runCatching {
                listener.accept().use { s ->
                    s.getInputStream().read()
                    s.getOutputStream().write("{\"jsonrpc\":\"2.0\",\"id\":0,\"error\":{\"code\":1,\"message\":\"no\"}}\n".toByteArray())
                }
            }
        }.apply { isDaemon = true }.start()
        val list = servers(listener.localPort, fakeServer(10))
        val prober = ServerProber(list, loopback, timeoutMs = 1_000)
        assertEquals(listOf(1), prober.ranking(prober.probe()))
    }

    /** Real measurement, read only (server.version), opt-in like the other integration tests. */
    @Test
    fun `real servers - measure the three public servers through pinned TLS`() = runBlocking {
        assumeTrue("set GAELIUM_ELECTRUM_IT=1", System.getenv("GAELIUM_ELECTRUM_IT") == "1")
        val prober = ServerProber(AppNetwork.servers, AppNetwork.probeConnectionFactory())
        val probes = prober.probe()
        probes.forEach { println("[server-probe] real ${it.server.host}: ${it.latencyMs ?: "left out"} ms ${it.error ?: ""}") }
        println("[server-probe] real ranking: ${prober.ranking(probes).map { AppNetwork.servers[it].host }}")
        assertTrue(prober.ranking(probes).isNotEmpty())
    }
}
