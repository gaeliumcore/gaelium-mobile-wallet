package io.gaelium.wallet.tx.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TransactionDao {
    @Query("SELECT * FROM tx_history WHERE walletAddress = :addr ORDER BY height DESC, timestamp DESC")
    fun getAll(addr: String): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM tx_history WHERE walletAddress = :addr ORDER BY height DESC, timestamp DESC")
    suspend fun getAllOnce(addr: String): List<TransactionEntity>

    @Query("SELECT * FROM tx_history WHERE txid = :txid")
    suspend fun getByTxid(txid: String): TransactionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(txs: List<TransactionEntity>)

    @Query("UPDATE tx_history SET height = :height, timestamp = :ts, confirmations = :conf WHERE txid = :txid")
    suspend fun updateConfirmation(txid: String, height: Int, ts: Long, conf: Int)

    @Query("DELETE FROM tx_history WHERE walletAddress = :addr")
    suspend fun clearForAddress(addr: String)
}
