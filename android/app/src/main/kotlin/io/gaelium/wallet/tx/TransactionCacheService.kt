package io.gaelium.wallet.tx

import io.gaelium.wallet.tx.db.IntegrityAlert
import io.gaelium.wallet.tx.db.TransactionDao
import io.gaelium.wallet.tx.db.TransactionEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

fun interface HistoryFetcher {
    suspend fun fetch(scripthash: String, address: String, limit: Int, offset: Int): HistoryPage
}

class TransactionCacheService(
    private val dao: TransactionDao,
    private val fetcher: HistoryFetcher,
) {
    constructor(dao: TransactionDao, networkService: TransactionHistoryService) : this(
        dao = dao,
        fetcher = HistoryFetcher { sh, addr, limit, offset ->
            networkService.fetchHistory(sh, addr, limit, offset)
        },
    )
    private val _alerts = MutableStateFlow<List<IntegrityAlert>>(emptyList())
    val alerts: StateFlow<List<IntegrityAlert>> = _alerts.asStateFlow()

    fun getCachedHistory(address: String): Flow<List<TransactionEntity>> =
        dao.getAll(address)

    suspend fun refresh(scripthash: String, address: String) {
        val page = fetcher.fetch(scripthash, address, limit = 200, offset = 0)
        mergeIntoCache(page.transactions, address)
    }

    private suspend fun mergeIntoCache(networkTxs: List<TxSummary>, address: String) {
        val newAlerts = mutableListOf<IntegrityAlert>()
        val toInsert = mutableListOf<TransactionEntity>()
        val now = System.currentTimeMillis()

        for (tx in networkTxs) {
            val cached = dao.getByTxid(tx.txid)
            if (cached == null) {
                toInsert.add(tx.toEntity(address, now))
            } else {
                // Confirmed TX should not mutate
                if (cached.confirmations > 0) {
                    checkIntegrity(cached, tx, newAlerts)
                }
                // Update confirmation status (mempool → confirmed, or new conf count)
                val height = tx.blockHeight ?: 0
                dao.updateConfirmation(tx.txid, height, tx.timestamp, tx.confirmations)
            }
        }

        if (toInsert.isNotEmpty()) {
            dao.insertAll(toInsert)
        }

        if (newAlerts.isNotEmpty()) {
            _alerts.value = _alerts.value + newAlerts
        }
    }

    private fun checkIntegrity(
        cached: TransactionEntity,
        server: TxSummary,
        alerts: MutableList<IntegrityAlert>,
    ) {
        if (cached.amountSats != server.netAmountSats) {
            alerts.add(
                IntegrityAlert(
                    txid = cached.txid,
                    fieldChanged = "amount",
                    cachedValue = cached.amountSats.toString(),
                    serverValue = server.netAmountSats.toString(),
                    firstSeenAt = cached.firstSeenAt,
                ),
            )
        }
        val serverDir = server.direction.toDbString()
        if (cached.direction != serverDir) {
            alerts.add(
                IntegrityAlert(
                    txid = cached.txid,
                    fieldChanged = "direction",
                    cachedValue = cached.direction,
                    serverValue = serverDir,
                    firstSeenAt = cached.firstSeenAt,
                ),
            )
        }
    }

    fun dismissAlerts() {
        _alerts.value = emptyList()
    }
}

private fun TxSummary.toEntity(address: String, now: Long) = TransactionEntity(
    txid = txid,
    height = blockHeight ?: 0,
    timestamp = timestamp,
    amountSats = netAmountSats,
    feeSats = feeSats,
    direction = direction.toDbString(),
    counterpartyAddress = counterpartyAddress,
    confirmations = confirmations,
    walletAddress = address,
    firstSeenAt = now,
)

private fun TxDirection.toDbString(): String = when (this) {
    TxDirection.Received -> "IN"
    TxDirection.Sent -> "OUT"
    TxDirection.SelfTransfer -> "SELF"
}
