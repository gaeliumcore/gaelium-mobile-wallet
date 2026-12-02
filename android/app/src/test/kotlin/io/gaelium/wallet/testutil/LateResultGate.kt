package io.gaelium.wallet.testutil

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

/**
 * Deterministic stand-in for a network load, controlled by the test.
 *
 * Every caller of [await] suspends until the test calls [release]. The wait
 * runs in [NonCancellable] on purpose: the load really finishes AFTER the
 * test has locked the wallet, even if the caller was cancelled, which is the
 * exact situation the lock guards must handle. No real thread, no delay.
 */
class LateResultGate<T> {
    private val result = CompletableDeferred<T>()

    /** Number of callers currently waiting (or that have waited) on the gate. */
    var callers: Int = 0
        private set

    /** Number of waits that completed with the released result (counted even for a cancelled caller). */
    var delivered: Int = 0
        private set

    private val callerJobs = mutableListOf<Job>()

    /** True if every caller's coroutine has been cancelled (the lock cancelled the loads). */
    fun allCallersCancelled(): Boolean = callerJobs.isNotEmpty() && callerJobs.all { it.isCancelled }

    suspend fun await(): T {
        callers++
        currentCoroutineContext()[Job]?.let { callerJobs.add(it) }
        return withContext(NonCancellable) {
            result.await().also { delivered++ }
        }
    }

    fun release(value: T) {
        result.complete(value)
    }
}
