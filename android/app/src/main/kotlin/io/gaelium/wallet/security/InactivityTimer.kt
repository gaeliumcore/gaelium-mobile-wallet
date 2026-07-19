package io.gaelium.wallet.security

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class InactivityTimer(
    private val scope: CoroutineScope,
    private val timeoutMs: Long,
    private val onTimeout: () -> Unit,
) {
    private var job: Job? = null

    fun start() {
        job = scope.launch {
            delay(timeoutMs)
            onTimeout()
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
    }

    fun reset() {
        cancel()
        start()
    }

    companion object {
        const val AUTO_LOCK_TIMEOUT_MS = 5L * 60 * 1000 // 5 minutes
    }
}
