package io.gaelium.wallet.tx.db

data class IntegrityAlert(
    val txid: String,
    val fieldChanged: String,
    val cachedValue: String,
    val serverValue: String,
    val firstSeenAt: Long,
)
