package io.gaelium.wallet.tx

sealed interface TxDirection {
    data object Received : TxDirection
    data object Sent : TxDirection
    data object SelfTransfer : TxDirection
}
