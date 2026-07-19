package io.gaelium.wallet.tx

data class TxDetail(
    val txid: String,
    val direction: TxDirection,
    val netAmountSats: Long,
    val feeSats: Long,
    val counterpartyAddress: String,
    val confirmations: Int,
    val blockHeight: Int?,
    val timestamp: Long,
    val inputsCount: Int,
    val outputsCount: Int,
    val allInputAddresses: List<String>,
    val allOutputAddresses: List<String>,
)
