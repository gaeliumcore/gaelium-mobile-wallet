package io.gaelium.wallet.config

/**
 * Runtime configuration for the wallet.
 *
 * Values here are development defaults. In v1 they will be sourced from
 * a persistent user configuration (which Electrum server to trust, which
 * addresses belong to the wallet, etc.).
 *
 * For the current dev iteration, everything is hardcoded to the N1 test
 * environment.
 */
object WalletConfig {
    /**
     * The single wallet address observed by the Home screen during dev.
     * This is address B from the 8.10 broadcast test funds. It holds
     * ~9.99 GAEL that stays available for repeated write-path tests.
     *
     * In v1, multi-address support will replace this constant with a
     * proper wallet made of user-owned keys.
     */
    const val OBSERVED_ADDRESS = "GLszbLzdcYCCe65XYTwZZSeCGKTXcaYthL"
}
