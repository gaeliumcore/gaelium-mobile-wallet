package io.gaelium.wallet.security

import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.gaelium.wallet.state.WalletStateHolder
import kotlinx.coroutines.CoroutineScope

/**
 * Process-wide (ProcessLifecycleOwner), so the icon, the recent apps list
 * and a notification all come back through the same [onStart].
 *
 * The rule is [AutoLockClock]: elapsed time measured at the return, which
 * does not depend on anything running in the background. The
 * background countdown is kept only as an extra: when the process does
 * run, it wipes the wallet from memory without waiting for the return.
 */
class AppLifecycleObserver(
    private val walletStateHolder: WalletStateHolder,
    scope: CoroutineScope,
    timeoutMs: Long = InactivityTimer.AUTO_LOCK_TIMEOUT_MS,
    now: () -> Long = SystemClock::elapsedRealtime,
    /** Back in the foreground: biometric state read again (the fingerprints may have changed). */
    private val onForeground: () -> Unit = {},
) : DefaultLifecycleObserver {

    private val clock = AutoLockClock(now, timeoutMs)

    private val timer = InactivityTimer(
        scope = scope,
        timeoutMs = timeoutMs,
        onTimeout = { walletStateHolder.lock() },
    )

    override fun onStop(owner: LifecycleOwner) {
        clock.onBackground()
        timer.start()
    }

    override fun onStart(owner: LifecycleOwner) {
        timer.cancel()
        if (clock.onForeground()) walletStateHolder.lock()
        onForeground()
    }
}
