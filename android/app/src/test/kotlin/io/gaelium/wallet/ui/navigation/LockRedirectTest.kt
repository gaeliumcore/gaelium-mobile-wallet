package io.gaelium.wallet.ui.navigation

import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.state.bootstrapLegacyDev
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Automatic lock leads back to the unlock screen. */
class LockRedirectTest {

    @get:Rule val tmp = TemporaryFolder()

    private val openWalletRoutes = listOf(
        Destinations.HOME,
        Destinations.RECEIVE,
        Destinations.SEND,
        Destinations.SETTINGS,
        Destinations.SHOW_KEY,
        Destinations.SCAN_QR,
        Destinations.HISTORY,
        Destinations.TX_DETAIL,
        Destinations.ACCOUNTS,
        Destinations.ADD_ACCOUNT,
        Destinations.SHOW_ACCOUNT_KEY,
    )

    @Test
    fun `a lock on any open-wallet screen leads to unlock`() {
        for (route in openWalletRoutes) {
            assertEquals(route, Destinations.UNLOCK, lockRedirectTarget(route, WalletState.Locked))
        }
    }

    @Test
    fun `screens that do not show an open wallet are left alone`() {
        for (route in listOf(
            null,
            Destinations.BOOT,
            Destinations.SPLASH,
            Destinations.UNLOCK,
            Destinations.UNLOCK_THEN_SETTINGS,
            Destinations.CREATE,
            Destinations.IMPORT,
            Destinations.RESTORE,
            Destinations.REPLACE,
        )) {
            assertNull("$route", lockRedirectTarget(route, WalletState.Locked))
        }
    }

    @Test
    fun `nothing happens while the wallet is unlocked`() {
        val holder = WalletStateHolder(tmp.root)
        holder.bootstrapLegacyDev()
        for (route in openWalletRoutes) {
            assertNull(route, lockRedirectTarget(route, holder.state.value))
        }
    }
}
