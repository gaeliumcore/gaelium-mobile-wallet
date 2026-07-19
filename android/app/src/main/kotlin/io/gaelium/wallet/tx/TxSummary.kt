package io.gaelium.wallet.tx

data class TxSummary(
    val txid: String,
    val direction: TxDirection,
    /** Signed net amount in satoshis: positive = received, negative = sent, zero = self. */
    val netAmountSats: Long,
    /** Fee in satoshis. -1 if unknown (confirmed tx where fee was not computed). */
    val feeSats: Long,
    val counterpartyAddress: String,
    val confirmations: Int,
    val blockHeight: Int?,
    val timestamp: Long,
)
