package io.gaelium.wallet.electrum

import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.network.tls.ServerFingerprint
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A server response is bounded in size, not only in time.
 */
class BoundedLineReaderTest {

    private val max = BoundedLineReader.MAX_LINE_BYTES
    private val nineMiB = 9 * 1024 * 1024

    /** [total] bytes of 'a', then end of stream, served at most [chunk] bytes per read. */
    private class Filler(private val total: Int, private val chunk: Int, private val tail: ByteArray = ByteArray(0)) :
        InputStream() {
        var served = 0
            private set

        override fun read(): Int = throw UnsupportedOperationException()

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val all = total + tail.size
            if (served >= all) return -1
            val n = minOf(len, chunk, all - served)
            for (k in 0 until n) {
                val pos = served + k
                b[off + k] = if (pos < total) 'a'.code.toByte() else tail[pos - total]
            }
            served += n
            return n
        }
    }

    @Test
    fun `9 MiB without a newline is refused and the memory stays bounded`() {
        val source = Filler(nineMiB, chunk = 64 * 1024)
        val reader = BoundedLineReader(source)
        try {
            reader.readLine()
            fail("A 9 MiB line must be refused")
        } catch (e: ElectrumException.NetworkError) {
            assertTrue(e.message!!.contains("8 MiB"))
        }
        // Refused as soon as the limit is passed: the rest is never read nor kept.
        assertTrue("read ${source.served}", source.served <= max + 1 + 8192)
        assertTrue("buffer ${reader.bufferCapacity}", reader.bufferCapacity <= max + 1 + 8192)
    }

    @Test
    fun `a line of exactly 8 MiB passes, and the next line too`() {
        val reader = BoundedLineReader(Filler(max, chunk = 64 * 1024, tail = "\n{\"next\":1}\n".toByteArray()))
        val line = reader.readLine()!!
        assertEquals(max, line.length)
        assertEquals("{\"next\":1}", reader.readLine())
        assertNull(reader.readLine())
    }

    @Test
    fun `the newline search is linear, even with small chunks`() {
        // 8 MiB in 1 KiB chunks: 8192 reads. Rescanning from the start on
        // each read would be about 3.4e10 comparisons; here each byte is
        // searched once.
        val total = max
        val reader = BoundedLineReader(Filler(total, chunk = 1024, tail = "\n".toByteArray()))
        val started = System.nanoTime()
        assertEquals(total, reader.readLine()!!.length)
        val ms = (System.nanoTime() - started) / 1_000_000
        assertEquals((total + 1).toLong(), reader.scannedBytes)
        println("[bounded-reader] 8 MiB line in 1 KiB chunks: ${reader.scannedBytes} bytes searched, $ms ms")
    }

    @Test
    fun `several messages in one chunk are all delivered, like BufferedReader`() {
        val reader = BoundedLineReader(ByteArrayInputStream("one\ntwo\r\n\nlast".toByteArray()))
        assertEquals("one", reader.readLine())
        assertEquals("two", reader.readLine())
        assertEquals("", reader.readLine())
        assertEquals("last", reader.readLine())
        assertNull(reader.readLine())
    }

    // ---- fake server, real sockets ----

    private val servers = ArrayList<ServerSocket>()

    @After
    fun closeServers() {
        servers.forEach { runCatching { it.close() } }
    }

    /**
     * Accepts one connection, reads one request line, sends [payload], then
     * waits up to 5 s for the client to close (latch [clientClosed]); if the
     * client never closes, the server closes after that delay.
     */
    private inner class FakeServer(private val payload: (java.io.OutputStream) -> Unit) {
        val socket = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).also { servers += it }
        val clientClosed = CountDownLatch(1)

        init {
            Thread {
                try {
                    socket.accept().use { s ->
                        s.getInputStream().let { input -> while (input.read() != '\n'.code) Unit }
                        try {
                            payload(s.getOutputStream())
                            s.getOutputStream().flush()
                            s.soTimeout = 5_000
                            if (s.getInputStream().read() == -1) clientClosed.countDown()
                        } catch (_: java.net.SocketTimeoutException) {
                            // The client kept the connection open: NOT closed.
                        } catch (_: IOException) {
                            clientClosed.countDown() // reset / broken pipe: the client closed
                        }
                    }
                } catch (_: IOException) {
                }
            }.apply { isDaemon = true }.start()
        }

        val fingerprint = ServerFingerprint("127.0.0.1", socket.localPort, ByteArray(32))

        fun connect(): Socket = Socket(InetAddress.getLoopbackAddress(), socket.localPort)
    }

    private fun pool(server: ServerFingerprint) = ServerPool(
        listOf(server)
    )

    private fun factoryFor(fake: FakeServer) = object : ConnectionFactory {
        override fun connect(server: ServerFingerprint): Socket = fake.connect()
    }

    private fun sendFiller(out: java.io.OutputStream, bytes: Int) {
        val block = ByteArray(64 * 1024) { 'a'.code.toByte() }
        var left = bytes
        while (left > 0) {
            val n = minOf(left, block.size)
            out.write(block, 0, n)
            left -= n
        }
    }

    @Test
    fun `client - a server sending 9 MiB without newline gets a network error and a closed connection`() = runBlocking {
        val server = FakeServer { out -> sendFiller(out, nineMiB) }
        val client = ElectrumClient(pool(server.fingerprint), factoryFor(server))
        try {
            client.call("server.version", JsonArray(emptyList()))
            fail("9 MiB without newline must be refused")
        } catch (e: ElectrumException.NetworkError) {
            assertTrue(e.message, e.message!!.contains("larger than 8 MiB"))
        }
        assertTrue("connection must be closed by the client", server.clientClosed.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun `client - a normal response just under the limit passes`() = runBlocking {
        val result = "b".repeat(max - 64)
        val server = FakeServer { out ->
            out.write("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"$result\"}\n".toByteArray())
        }
        val client = ElectrumClient(pool(server.fingerprint), factoryFor(server))
        val answer = client.call("server.version", JsonArray(emptyList()))
        assertEquals(result.length, answer.jsonPrimitive.content.length)
    }

    @Test
    fun `subscription - 9 MiB without newline fails the request and closes the connection`() = runBlocking {
        val server = FakeServer { out -> sendFiller(out, nineMiB) }
        val sub = ElectrumSubscriptionClient(
            serverPool = pool(server.fingerprint),
            connectionFactory = factoryFor(server),
            requestTimeoutMs = 20_000L,
            autoReconnect = false,
            transportFactory = { SocketClientTransport(server.connect()) },
        )
        sub.start(this)
        while (!sub.connected.value) kotlinx.coroutines.delay(10)
        try {
            sub.request("server.version", JsonArray(emptyList()))
            fail("9 MiB without newline must be refused")
        } catch (e: ElectrumException.NetworkError) {
            assertEquals("Connection lost", e.message)
        }
        assertTrue("connection must be closed by the client", server.clientClosed.await(5, TimeUnit.SECONDS))
        sub.disconnect()
    }
}
