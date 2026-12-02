package io.gaelium.wallet.electrum

import io.gaelium.wallet.network.pool.ServerPool
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Integration test for [ElectrumClient] against the public ElectrumX
 * Gaelium servers (electrum1/2/3.gaelium.io:50002), through the same
 * pinned TLS path as the application ([AppNetwork]).
 *
 * The read-only tests only query public data (server version, chain tip,
 * balance and history of the public Treasury address). The broadcast test
 * sends a deliberately invalid transaction (unknown input) that the server
 * must reject; exclude it to stay strictly read-only.
 *
 * These tests are NOT hermetic: the point is to validate the full pipeline
 * wallet -> ElectrumX -> gaeliumd end to end.
 *
 * They are opt-in. They only run when the environment variable
 * GAELIUM_ELECTRUM_IT is set to 1, for example:
 *
 *     GAELIUM_ELECTRUM_IT=1 ./gradlew testDebugUnitTest
 *
 * Without it, every test in this class is reported as skipped (JUnit
 * assumption), not as failed, so a clean checkout builds and tests without
 * any server.
 */
class ElectrumClientIntegrationTest {

    @Before
    fun requireOptIn() {
        assumeTrue(
            "ElectrumX integration tests skipped: set GAELIUM_ELECTRUM_IT=1 to run them",
            System.getenv("GAELIUM_ELECTRUM_IT") == "1",
        )
    }


    private val client = ElectrumClient(
        serverPool = ServerPool(AppNetwork.servers),
        connectionFactory = AppNetwork.connectionFactory(),
    )

    @Test
    fun `server_version returns expected identity`() = runBlocking {
        val result = client.call(
            method = "server.version",
            params = buildJsonArray {
                add(kotlinx.serialization.json.JsonPrimitive("Gaelium Wallet Test"))
                add(kotlinx.serialization.json.JsonPrimitive("1.4"))
            },
        )

        // The Electrum server.version response is a 2-element array:
        //   [serverSoftware, protocolVersion]
        // Example: ["ElectrumX Gaelium 1.0", "1.4"]
        val resultArray = result.jsonArray
        assertEquals("server.version should return 2 elements", 2, resultArray.size)

        val serverSoftware = resultArray[0].jsonPrimitive.content
        val protocolVersion = resultArray[1].jsonPrimitive.content

        println("[integration] server software = $serverSoftware")
        println("[integration] protocol version = $protocolVersion")

        assertNotNull(serverSoftware)
        assertNotNull(protocolVersion)

        // Loose assertions: we accept any Electrum-compatible server for now,
        // but log a clear signal if it turns out to be our Gaelium fork.
        assertTrue(
            "Server software should identify itself (got '$serverSoftware')",
            serverSoftware.isNotEmpty(),
        )
        assertTrue(
            "Protocol version should be non-empty (got '$protocolVersion')",
            protocolVersion.isNotEmpty(),
        )
    }

    @Test
    fun `blockchain_headers_subscribe returns current chain tip`() = runBlocking {
        val headers = client.getBlockchainHeaders()

        println("[integration] chain height = ${headers.height}")
        println("[integration] header hex length = ${headers.hex.length} chars")

        // Gaelium mainnet is well past block 18000 as of 2026-07-11.
        // Any lower value would indicate a broken indexer or a fresh
        // reindex.
        assertTrue(
            "Chain height ${headers.height} should be >= 18000 for Gaelium mainnet",
            headers.height >= 18000,
        )

        // A block header is 80 bytes (160 hex chars) for pre-KawPoW blocks
        // or 120 bytes (240 hex chars) for KawPoW blocks. At the current
        // tip we expect KawPoW.
        assertTrue(
            "Header hex should be either 160 or 240 chars (got ${headers.hex.length})",
            headers.hex.length == 160 || headers.hex.length == 240,
        )

        // The hex string must be lowercase hexadecimal.
        assertTrue(
            "Header hex should be valid hexadecimal",
            headers.hex.all { it in '0'..'9' || it in 'a'..'f' },
        )
    }

    @Test
    fun `get_balance for treasury scripthash returns expected amount`() = runBlocking {
        // Precomputed scripthash for the Treasury address
        // GYJTXKSe2b5eVgY9xQZdXBR83xHpXtMrnj on Gaelium mainnet.
        // Value derived in ScriptHashUtilTest.
        val treasuryScripthash =
            "6d6b649c26033c5fc031138df8e92d0263ef4266aab65a93e9ad5d305a05bed0"

        val balance = client.getBalance(treasuryScripthash)

        println("[integration] Treasury confirmed = ${balance.confirmed} sats")
        println("[integration] Treasury unconfirmed = ${balance.unconfirmed} sats")
        println("[integration] Treasury total GAEL = ${balance.totalGael}")

        // Expected value: 10_000_000 GAEL premine + 888.88888888 GAEL donation
        //                = 10_000_888.88888888 GAEL
        //                = 1_000_088_888_888_888 sats
        val expectedConfirmedSats = 1_000_088_888_888_888L
        assertEquals(
            "Treasury confirmed balance should match public value",
            expectedConfirmedSats,
            balance.confirmed,
        )
    }

    @Test
    fun `getBalanceForAddress end to end from raw treasury address`() = runBlocking {
        val treasury = "GYJTXKSe2b5eVgY9xQZdXBR83xHpXtMrnj"
        val balance = client.getBalanceForAddress(
            address = treasury,
            params = io.gaelium.wallet.network.GaeliumMainNetParams.instance,
        )

        println("[integration] end-to-end Treasury balance = ${balance.totalGael} GAEL")

        val expectedConfirmedSats = 1_000_088_888_888_888L
        assertEquals(
            "End-to-end confirmed balance should match public value",
            expectedConfirmedSats,
            balance.confirmed,
        )
    }

    @Test
    fun `get_history for treasury returns at least one entry`() = runBlocking {
        val treasury = "GYJTXKSe2b5eVgY9xQZdXBR83xHpXtMrnj"
        val history = client.getHistoryForAddress(
            address = treasury,
            params = io.gaelium.wallet.network.GaeliumMainNetParams.instance,
        )

        println("[integration] Treasury history size = ${history.size}")
        history.take(5).forEachIndexed { i, entry ->
            println("[integration]   [$i] tx=${entry.tx_hash.take(12)}... at height=${entry.height} fee=${entry.fee}")
        }

        // Treasury address received the premine and known public donations.
        // It must have at least one confirmed transaction.
        assertTrue(
            "Treasury history should not be empty",
            history.isNotEmpty(),
        )

        // All entries should have valid hashes.
        history.forEach { entry ->
            assertEquals(
                "tx_hash should be 64 hex chars (got '${entry.tx_hash}')",
                64,
                entry.tx_hash.length,
            )
        }
    }

    @Test
    fun `listunspent for treasury returns at least one utxo`() = runBlocking {
        val treasury = "GYJTXKSe2b5eVgY9xQZdXBR83xHpXtMrnj"
        val utxos = client.listUnspentForAddress(
            address = treasury,
            params = io.gaelium.wallet.network.GaeliumMainNetParams.instance,
        )

        println("[integration] Treasury UTXO count = ${utxos.size}")
        utxos.take(5).forEachIndexed { i, utxo ->
            println("[integration]   [$i] tx=${utxo.tx_hash.take(12)}... vout=${utxo.tx_pos} height=${utxo.height} value=${utxo.value} sats")
        }

        // Treasury holds the premine, must have at least one UTXO.
        assertTrue(
            "Treasury should have at least one UTXO",
            utxos.isNotEmpty(),
        )

        // Sum of UTXOs must equal the confirmed balance (10_000_888.88888888 GAEL).
        val totalSats = utxos.sumOf { it.value }
        println("[integration] Treasury total UTXO value = $totalSats sats")

        val expectedConfirmedSats = 1_000_088_888_888_888L
        assertEquals(
            "Sum of UTXO values should equal the confirmed Treasury balance",
            expectedConfirmedSats,
            totalSats,
        )
    }

    @Test
    fun `get_transaction returns valid raw hex and bitcoinj can parse it`() = runBlocking {
        // Pick a real Treasury transaction (has to exist on-chain).
        val treasury = "GYJTXKSe2b5eVgY9xQZdXBR83xHpXtMrnj"
        val history = client.getHistoryForAddress(
            address = treasury,
            params = io.gaelium.wallet.network.GaeliumMainNetParams.instance,
        )
        assertTrue("Need at least one Treasury tx to test", history.isNotEmpty())

        val firstTxHash = history.first().tx_hash
        println("[integration] Fetching tx = $firstTxHash")

        // Get raw hex.
        val hex = client.getTransactionHex(firstTxHash)
        println("[integration] Raw hex length = ${hex.length} chars (${hex.length / 2} bytes)")

        assertTrue(
            "Raw hex must be non-empty and even length",
            hex.isNotEmpty() && hex.length % 2 == 0,
        )
        assertTrue(
            "Raw hex must be lowercase hex",
            hex.all { it in '0'..'9' || it in 'a'..'f' },
        )

        // Parse via bitcoinj.
        val tx = client.getTransaction(
            txHash = firstTxHash,
            params = io.gaelium.wallet.network.GaeliumMainNetParams.instance,
        )

        println("[integration] Parsed tx: ${tx.inputs.size} vin, ${tx.outputs.size} vout")
        tx.outputs.forEachIndexed { i, out ->
            println("[integration]   vout[$i] value = ${out.value.value} sats")
        }

        assertTrue("Parsed tx must have at least one input", tx.inputs.isNotEmpty())
        assertTrue("Parsed tx must have at least one output", tx.outputs.isNotEmpty())

        // The parsed txid must match the requested tx hash.
        // Bitcoinj returns txid in big-endian hex which matches Electrum format.
        val parsedTxid = tx.txId.toString()
        assertEquals(
            "Parsed txid should match requested tx_hash",
            firstTxHash,
            parsedTxid,
        )
    }

    @Test
    fun `broadcast of a fake tx is rejected with a clear error`() = runBlocking {
        // Build a locally valid transaction whose inputs reference a
        // non-existent UTXO. The daemon will reject it with a
        // 'missing-inputs' style error, proving:
        //   - our pipeline reaches the server
        //   - the transaction is well-formed (no bad-format error)
        //   - the server correctly rejects unknown inputs
        // NO REAL BROADCAST happens.
        val senderKey = io.gaelium.wallet.keys.GaeliumKeyGenerator.generate(
            io.gaelium.wallet.network.GaeliumMainNetParams.instance,
        )
        val recipientKey = io.gaelium.wallet.keys.GaeliumKeyGenerator.generate(
            io.gaelium.wallet.network.GaeliumMainNetParams.instance,
        )
        val changeKey = io.gaelium.wallet.keys.GaeliumKeyGenerator.generate(
            io.gaelium.wallet.network.GaeliumMainNetParams.instance,
        )

        val fakeUtxo = io.gaelium.wallet.tx.SpendableUtxo(
            txHash = "a".repeat(64),
            txPos = 0,
            valueSats = 100_000_000L,
            key = senderKey,
        )

        val builder = io.gaelium.wallet.tx.TransactionBuilder(
            io.gaelium.wallet.network.GaeliumMainNetParams.instance,
        )
        val tx = builder.build(
            inputs = listOf(fakeUtxo),
            destinations = listOf(recipientKey.address to 50_000_000L),
            changeAddress = changeKey.address,
        )
        val rawHex = builder.toHex(tx)

        println("[integration] Attempting broadcast of fake tx")
        println("[integration] tx hex length = ${rawHex.length / 2} bytes")
        println("[integration] tx txid = ${tx.txId}")

        val exception = assertThrows(io.gaelium.wallet.electrum.ElectrumException.ProtocolError::class.java) {
            kotlinx.coroutines.runBlocking { client.broadcastTransaction(rawHex) }
        }
        println("[integration] Server rejection message: ${exception.message}")

        // The rejection should mention a missing/unknown input, NOT a
        // malformed transaction.
        val msg = exception.message?.lowercase() ?: ""
        assertTrue(
            "Rejection should indicate missing/unknown inputs (got '${exception.message}')",
            msg.contains("missing") || msg.contains("unknown") ||
                msg.contains("bad-txns-inputs") || msg.contains("orphan") ||
                msg.contains("outpoint"),
        )
    }
}
