package io.gaelium.wallet.tx

import io.gaelium.wallet.tx.db.TransactionEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TransactionCacheServiceTest {

    private lateinit var dao: FakeTransactionDao
    private val address = "GTestAddress123"
    private val scripthash = "fakescripthash"

    @Before
    fun setup() {
        dao = FakeTransactionDao()
    }

    private fun cacheService(vararg txs: TxSummary): TransactionCacheService {
        val fetcher = HistoryFetcher { _, _, _, _ ->
            HistoryPage(txs.toList(), txs.size)
        }
        return TransactionCacheService(dao, fetcher)
    }

    private fun txSummary(
        txid: String = "a".repeat(64),
        direction: TxDirection = TxDirection.Received,
        amount: Long = 100_000_000L,
        fee: Long = 10_000L,
        counterparty: String = "GotherAddr",
        confirmations: Int = 10,
        blockHeight: Int? = 100,
        timestamp: Long = 1700000000L,
    ) = TxSummary(txid, direction, amount, fee, counterparty, confirmations, blockHeight, timestamp)

    @Test
    fun `getCachedHistory returns cached entries immediately`() = runTest {
        val entity = TransactionEntity(
            txid = "a".repeat(64),
            height = 100,
            timestamp = 1700000000L,
            amountSats = 500_000L,
            feeSats = 1000L,
            direction = "IN",
            counterpartyAddress = "Gother",
            confirmations = 5,
            walletAddress = address,
            firstSeenAt = System.currentTimeMillis(),
        )
        dao.insertAll(listOf(entity))

        val service = cacheService()
        val cached = service.getCachedHistory(address).first()
        assertEquals(1, cached.size)
        assertEquals("a".repeat(64), cached[0].txid)
    }

    @Test
    fun `refresh inserts new TX to cache`() = runTest {
        val tx = txSummary(txid = "b".repeat(64))
        val service = cacheService(tx)

        service.refresh(scripthash, address)

        val cached = dao.getAllOnce(address)
        assertEquals(1, cached.size)
        assertEquals("b".repeat(64), cached[0].txid)
        assertEquals(100_000_000L, cached[0].amountSats)
        assertEquals("IN", cached[0].direction)
    }

    @Test
    fun `refresh with mempool to confirmed transition updates without alert`() = runTest {
        // Pre-populate with mempool entry (height=0, confirmations=0)
        val entity = TransactionEntity(
            txid = "c".repeat(64),
            height = 0,
            timestamp = 1700000000L,
            amountSats = 200_000L,
            feeSats = 5000L,
            direction = "IN",
            counterpartyAddress = "Gsender",
            confirmations = 0,
            walletAddress = address,
            firstSeenAt = System.currentTimeMillis(),
        )
        dao.insertAll(listOf(entity))

        // Network now says it's confirmed
        val tx = txSummary(
            txid = "c".repeat(64),
            amount = 200_000L,
            confirmations = 3,
            blockHeight = 500,
            timestamp = 1700001000L,
        )
        val service = cacheService(tx)
        service.refresh(scripthash, address)

        // Should update height/confirmations
        val updated = dao.getByTxid("c".repeat(64))!!
        assertEquals(500, updated.height)
        assertEquals(3, updated.confirmations)
        // No alerts
        assertTrue(service.alerts.value.isEmpty())
    }

    @Test
    fun `refresh with confirmed TX mutation triggers IntegrityAlert`() = runTest {
        // Pre-populate with confirmed entry
        val entity = TransactionEntity(
            txid = "d".repeat(64),
            height = 100,
            timestamp = 1700000000L,
            amountSats = 500_000L,
            feeSats = 5000L,
            direction = "IN",
            counterpartyAddress = "Gsender",
            confirmations = 10,
            walletAddress = address,
            firstSeenAt = 1699000000000L,
        )
        dao.insertAll(listOf(entity))

        // Network returns different amount for same confirmed tx
        val tx = txSummary(
            txid = "d".repeat(64),
            amount = 999_999L, // different!
            confirmations = 10,
            blockHeight = 100,
        )
        val service = cacheService(tx)
        service.refresh(scripthash, address)

        val alerts = service.alerts.value
        assertEquals(1, alerts.size)
        assertEquals("amount", alerts[0].fieldChanged)
        assertEquals("500000", alerts[0].cachedValue)
        assertEquals("999999", alerts[0].serverValue)
        assertEquals("d".repeat(64), alerts[0].txid)
    }

    @Test
    fun `clearForAddress removes all TX`() = runTest {
        dao.insertAll(listOf(
            TransactionEntity("x".repeat(64), 1, 100L, 100L, 10L, "IN", "G1", 1, address, 0L),
            TransactionEntity("y".repeat(64), 2, 200L, 200L, 20L, "OUT", "G2", 2, address, 0L),
        ))

        dao.clearForAddress(address)
        val remaining = dao.getAllOnce(address)
        assertTrue(remaining.isEmpty())
    }
}
