package io.gaelium.wallet.ui.splash

import io.gaelium.wallet.state.WalletStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SplashViewModelTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `no persisted wallet yields GoToSplash`() {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        val vm = SplashViewModel(holder)

        assertEquals(SplashDecision.GoToSplash, vm.decision.value)
    }

    @Test
    fun `persisted wallet yields GoToUnlock`() {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        // Create and persist a wallet so hasPersisted() returns true.
        runBlocking { holder.createNew("test-wallet", "password123".toCharArray()) }
        holder.lock()

        val vm = SplashViewModel(holder)

        assertEquals(SplashDecision.GoToUnlock, vm.decision.value)
    }
}
