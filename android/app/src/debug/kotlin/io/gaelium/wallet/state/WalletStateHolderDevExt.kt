package io.gaelium.wallet.state

import io.gaelium.wallet.config.WalletConfigSecrets
import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.wallet.Wallet
import io.gaelium.wallet.wallet.WalletSnapshot

/**
 * Debug-only extension: builds a single-key Wallet from
 * [WalletConfigSecrets.OBSERVED_WIF] in memory (no disk write) and
 * transitions to [WalletState.Unlocked].
 *
 * Used by JVM tests that need a quick unlocked holder without going
 * through the full onboarding flow. Not compiled in release builds.
 */
@Deprecated("Legacy dev bootstrap — remove when tests migrate to proper onboarding")
fun WalletStateHolder.bootstrapLegacyDev() {
    val params = GaeliumMainNetParams.instance
    val key = GaeliumKeyGenerator.fromWif(WalletConfigSecrets.OBSERVED_WIF.toCharArray(), params)
    val wallet = Wallet.fromSnapshot(
        WalletSnapshot(
            version = Wallet.SCHEMA_VERSION,
            name = WalletStateHolder.LEGACY_DEV_NAME,
            createdAt = System.currentTimeMillis(),
            wifs = listOf(key.privateKeyWif),
            defaultReceiveIndex = 0,
            defaultChangeIndex = 0,
        ),
        params,
    )
    forceState(
        WalletState.Unlocked(
            wallet = wallet,
            logicalName = WalletStateHolder.LEGACY_DEV_NAME,
        )
    )
}
