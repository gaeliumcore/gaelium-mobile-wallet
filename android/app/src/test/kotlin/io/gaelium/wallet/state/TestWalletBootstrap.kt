package io.gaelium.wallet.state

import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.wallet.Wallet
import io.gaelium.wallet.wallet.WalletSnapshot

/**
 * Test-only helper: puts [WalletStateHolder] in the Unlocked state with a
 * single-key wallet, in memory only (no disk write).
 *
 * The key is freshly generated for each call. It is a throwaway test key
 * that never holds funds, so the unit tests need no local secret file and
 * no real private key.
 */
fun WalletStateHolder.bootstrapLegacyDev() {
    val params = GaeliumMainNetParams.instance
    val key = GaeliumKeyGenerator.generate(params)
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
