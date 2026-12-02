package io.gaelium.wallet.ui.common

import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.tx.CoinScanner
import io.gaelium.wallet.tx.CoinSummary
import io.gaelium.wallet.tx.CoinbaseMemory
import io.gaelium.wallet.tx.RawTransactionSource
import io.gaelium.wallet.tx.TipHeightSource
import io.gaelium.wallet.tx.UtxoSource
import io.gaelium.wallet.tx.HistorySource
import io.gaelium.wallet.tx.OwnChangeRule
import io.gaelium.wallet.tx.WalletAddressSource
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder

/**
 * Loads the coins of an address sorted into Available / Pending / Maturing,
 * with EXACTLY the Send screen's logic ([CoinScanner]) and the same
 * coinbase memory: Home and Send show the same numbers.
 * Unit tests inject a controllable implementation so that the timing of a
 * result relative to a wallet lock is deterministic.
 */
fun interface CoinSummarySource {
    suspend fun summaryFor(address: String): CoinSummary

    companion object {
        fun fromElectrum(
            client: ElectrumClient,
            memory: CoinbaseMemory,
            ownChange: OwnChangeRule? = null,
        ): CoinSummarySource {
            val params = GaeliumMainNetParams.instance
            val scanner = CoinScanner(
                UtxoSource { client.listUnspentForAddress(it, params) },
                TipHeightSource { client.getBlockchainHeaders().height },
                RawTransactionSource { client.getTransactionHex(it) },
                params,
                memory,
                ownChange,
            )
            return CoinSummarySource { address -> scanner.scan(address) }
        }

        /**
         * The rule for the unconfirmed change of our own sends, on the
         * public addresses of the wallet open in [holder].
         */
        fun ownChangeRule(client: ElectrumClient, holder: WalletStateHolder): OwnChangeRule {
            val params = GaeliumMainNetParams.instance
            return OwnChangeRule(
                WalletAddressSource {
                    (holder.state.value as? WalletState.Unlocked)?.wallet?.allAddresses().orEmpty()
                },
                HistorySource { client.getHistoryForAddress(it, params) },
                params,
            )
        }
    }
}
