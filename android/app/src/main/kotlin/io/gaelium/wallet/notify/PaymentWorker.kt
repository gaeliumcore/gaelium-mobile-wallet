package io.gaelium.wallet.notify

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

/**
 * The periodic check. It receives only a Context and builds
 * what it needs itself: the [PaymentWatchStore] (public addresses and
 * tracking state), a network session on the pinned path, the notifier.
 * It never touches the application object, the wallet state or the
 * wallet file, and holds no key: see the architecture test.
 */
class PaymentWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val store = PaymentWatchStore(applicationContext.filesDir)
        if (!store.isEnabled()) {
            AndroidPaymentWorkScheduler(applicationContext).cancel()
            return Result.success()
        }
        if (store.accounts().isEmpty()) return Result.success()
        val session = ElectrumWatchSession.open() ?: return Result.success()
        try {
            PASS_LOCK.withLock {
                PaymentChecker(store, session, AndroidPaymentNotifier(applicationContext)).runPass()
            }
        } finally {
            session.close()
        }
        // Periodic: whatever happened, the next pass comes in 15 minutes at best.
        return Result.success()
    }

    private companion object {
        val PASS_LOCK = Mutex()
    }
}

interface PaymentWorkScheduler {
    fun schedule()
    fun cancel()
}

/**
 * Every 15 minutes at best (Android's minimum), only with a network, one
 * unique work. No battery optimisation exemption is requested.
 */
class AndroidPaymentWorkScheduler(private val context: Context) : PaymentWorkScheduler {

    override fun schedule() {
        val request = PeriodicWorkRequestBuilder<PaymentWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    override fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    companion object {
        const val WORK_NAME = "payment-notifications"
        const val INTERVAL_MINUTES = 15L
    }
}
