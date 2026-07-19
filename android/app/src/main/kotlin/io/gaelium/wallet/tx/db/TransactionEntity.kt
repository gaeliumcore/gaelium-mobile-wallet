package io.gaelium.wallet.tx.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "tx_history")
data class TransactionEntity(
    @PrimaryKey val txid: String,
    val height: Int,
    val timestamp: Long,
    val amountSats: Long,
    val feeSats: Long,
    val direction: String,
    val counterpartyAddress: String,
    val confirmations: Int,
    val walletAddress: String,
    val firstSeenAt: Long,
)
