package io.gaelium.wallet.tx

/** Loads a page of transaction history for an address (injectable in tests). */
fun interface HistoryFetcher {
    suspend fun fetch(scripthash: String, address: String, limit: Int, offset: Int): HistoryPage
}
