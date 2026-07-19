package io.gaelium.wallet

import android.app.Application
import androidx.lifecycle.ProcessLifecycleOwner
import io.gaelium.wallet.backup.WalletBackupService
import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.electrum.ElectrumSubscriptionClient
import io.gaelium.wallet.electrum.PlainConnectionFactory
import io.gaelium.wallet.electrum.TlsConnectionFactory
import io.gaelium.wallet.network.pool.AndroidServerPoolPersistence
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.security.AppLifecycleObserver
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.tx.TransactionCacheService
import io.gaelium.wallet.tx.TransactionHistoryService
import io.gaelium.wallet.tx.db.GaeliumDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Application subclass providing app-scoped singletons.
 *
 * Declared in AndroidManifest.xml via android:name=".GaeliumApplication".
 */
class GaeliumApplication : Application() {

    /** App-scoped wallet state holder. Survives Activity recreation. */
    lateinit var walletStateHolder: WalletStateHolder
        private set

    /** App-scoped backup service for encrypted wallet export. */
    lateinit var walletBackupService: WalletBackupService
        private set

    /** Shared persistent ElectrumX subscription client. */
    lateinit var subscriptionClient: ElectrumSubscriptionClient
        private set

    /** App-scoped ElectrumX request client with TLS + failover. */
    lateinit var electrumClient: ElectrumClient
        private set

    /** App-scoped transaction cache with integrity verification. */
    lateinit var transactionCacheService: TransactionCacheService
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()
        walletStateHolder = WalletStateHolder(filesDir)
        walletBackupService = WalletBackupService(filesDir, walletStateHolder)

        ProcessLifecycleOwner.get().lifecycle.addObserver(
            AppLifecycleObserver(walletStateHolder, appScope),
        )

        val serverPool = ServerPool(
            persistence = AndroidServerPoolPersistence(this),
        )

        val connectionFactory: ConnectionFactory =
            if (BuildConfig.USE_INSECURE_DEV_CONNECTION) {
                PlainConnectionFactory(
                    host = BuildConfig.DEV_HOST,
                    port = BuildConfig.DEV_PORT,
                )
            } else {
                TlsConnectionFactory()
            }

        electrumClient = ElectrumClient(
            serverPool = serverPool,
            connectionFactory = connectionFactory,
        )

        subscriptionClient = ElectrumSubscriptionClient(
            serverPool = serverPool,
            connectionFactory = connectionFactory,
        )

        val database = GaeliumDatabase.getInstance(this)
        transactionCacheService = TransactionCacheService(
            dao = database.transactionDao(),
            networkService = TransactionHistoryService(subscriptionClient),
        )
    }
}
