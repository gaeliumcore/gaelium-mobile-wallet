package io.gaelium.wallet.security

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.gaelium.wallet.state.WalletStateHolder
import kotlinx.coroutines.CoroutineScope

class AppLifecycleObserver(
    private val walletStateHolder: WalletStateHolder,
    scope: CoroutineScope,
    timeoutMs: Long = InactivityTimer.AUTO_LOCK_TIMEOUT_MS,
) : DefaultLifecycleObserver {

    private val timer = InactivityTimer(
        scope = scope,
        timeoutMs = timeoutMs,
        onTimeout = { walletStateHolder.lock() },
    )

    override fun onStop(owner: LifecycleOwner) {
        timer.start()
    }

    override fun onStart(owner: LifecycleOwner) {
        timer.cancel()
    }
}
