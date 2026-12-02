package io.gaelium.wallet.security

/**
 * Automatic lock on return. The time the app left the foreground
 * is noted on the clock given here, SystemClock.elapsedRealtime() in the
 * app: it keeps counting in deep sleep, unlike uptimeMillis(), which is
 * the time base of Handler.postDelayed and so of delay() on the main
 * dispatcher. When the app comes back, the wallet is locked if
 * [timeoutMs] or more went by. Nothing has to run while the app is in the
 * background, so a frozen or sleeping process cannot skip the lock.
 */
class AutoLockClock(
    private val now: () -> Long,
    private val timeoutMs: Long = InactivityTimer.AUTO_LOCK_TIMEOUT_MS,
) {
    private var leftAt: Long? = null

    fun onBackground() {
        leftAt = now()
    }

    /** True if the wallet must be locked now that the app is back. */
    fun onForeground(): Boolean {
        val since = leftAt ?: return false
        leftAt = null
        val away = now() - since
        // A clock that went backwards cannot be trusted: lock.
        return away < 0 || away >= timeoutMs
    }
}
