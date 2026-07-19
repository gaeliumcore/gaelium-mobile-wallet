package io.gaelium.wallet.tx

import io.gaelium.wallet.tx.db.TransactionDao
import io.gaelium.wallet.tx.db.TransactionEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

class FakeTransactionDao : TransactionDao {
    private val storage = mutableMapOf<String, TransactionEntity>()
    private val flow = MutableStateFlow(0) // bump to emit

    override fun getAll(addr: String): Flow<List<TransactionEntity>> =
        flow.map { storage.values.filter { it.walletAddress == addr }.sortedByDescending { it.height } }

    override suspend fun getAllOnce(addr: String): List<TransactionEntity> =
        storage.values.filter { it.walletAddress == addr }.sortedByDescending { it.height }

    override suspend fun getByTxid(txid: String): TransactionEntity? = storage[txid]

    override suspend fun insertAll(txs: List<TransactionEntity>) {
        txs.forEach { storage[it.txid] = it }
        flow.value++
    }

    override suspend fun updateConfirmation(txid: String, height: Int, ts: Long, conf: Int) {
        storage[txid]?.let {
            storage[txid] = it.copy(height = height, timestamp = ts, confirmations = conf)
            flow.value++
        }
    }

    override suspend fun clearForAddress(addr: String) {
        storage.entries.removeAll { it.value.walletAddress == addr }
        flow.value++
    }
}
