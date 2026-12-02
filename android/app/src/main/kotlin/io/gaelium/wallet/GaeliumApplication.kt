package io.gaelium.wallet

import android.app.Application
import androidx.lifecycle.ProcessLifecycleOwner
import io.gaelium.wallet.backup.WalletBackupService
import io.gaelium.wallet.electrum.ConnectionFactory
import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.electrum.ElectrumSubscriptionClient
import io.gaelium.wallet.electrum.AppNetwork
import io.gaelium.wallet.network.pool.ServerPool
import io.gaelium.wallet.security.AppLifecycleObserver
import io.gaelium.wallet.state.WalletStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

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


    /**
     * Verified "mining reward or not" answers per txid, in the cache
     * directory (clearing it breaks nothing). Shared by Send and Home.
     */
    lateinit var coinbaseMemory: io.gaelium.wallet.tx.CoinbaseMemory
        private set

    /** Biometric unlock: off by default, turned off on every wallet replacement. */
    lateinit var biometricUnlock: io.gaelium.wallet.security.biometric.BiometricUnlock
        private set

    /**
     * Payment notifications: public addresses and tracking state only,
     * outside wallets/. Off by default.
     */
    lateinit var paymentWatchStore: io.gaelium.wallet.notify.PaymentWatchStore
        private set

    lateinit var paymentWorkScheduler: io.gaelium.wallet.notify.PaymentWorkScheduler
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()
        paymentWatchStore = io.gaelium.wallet.notify.PaymentWatchStore(filesDir)
        paymentWorkScheduler = io.gaelium.wallet.notify.AndroidPaymentWorkScheduler(this)
        walletStateHolder = WalletStateHolder(
            baseDir = filesDir,
            activeAccountStore = io.gaelium.wallet.state.AndroidActiveAccountStore(this),
            onStoredWalletReplaced = {
                biometricUnlock.disableBecause(io.gaelium.wallet.security.biometric.BiometricOffReason.WALLET_REPLACED)
                // Payment notifications: the list of addresses is erased, rebuilt at the next unlock.
                paymentWatchStore.clearAccounts()
            },
        )
        biometricUnlock = io.gaelium.wallet.security.biometric.BiometricUnlock(
            capability = io.gaelium.wallet.security.biometric.AndroidBiometricCapability(this),
            keyStore = io.gaelium.wallet.security.biometric.AndroidBiometricKeyStore(),
            secretFile = io.gaelium.wallet.security.biometric.BiometricSecretFile(filesDir),
            verifyPassword = { password -> walletStateHolder.verifyPassword(password) },
        )
        walletBackupService = WalletBackupService(filesDir, walletStateHolder)
        coinbaseMemory = io.gaelium.wallet.tx.FileCoinbaseMemory(
            java.io.File(cacheDir, io.gaelium.wallet.tx.FileCoinbaseMemory.FILE_NAME),
        )

        // Payment notifications: the watched list follows the accounts of the unlocked wallet;
        // the periodic check is (re)scheduled if the option is on.
        io.gaelium.wallet.state.PaymentWatchBridge(walletStateHolder, paymentWatchStore).start(appScope)
        if (paymentWatchStore.isEnabled()) paymentWorkScheduler.schedule()

        ProcessLifecycleOwner.get().lifecycle.addObserver(
            AppLifecycleObserver(
                walletStateHolder,
                appScope,
                onForeground = { biometricUnlock.refresh() },
            ),
        )

        val serverPool = ServerPool(servers = AppNetwork.servers)
        // The primary is no longer drawn at random and kept forever: forget
        // the index stored by earlier versions.
        deleteSharedPreferences(LEGACY_SERVER_POOL_PREFS)
        // Measure the servers in parallel; the fastest becomes the primary
        // for this session, the others back it up in order of speed. Until
        // then (and if none answers) the list order and the usual failover apply.
        appScope.launch {
            val prober = io.gaelium.wallet.network.pool.ServerProber(
                AppNetwork.servers,
                AppNetwork.probeConnectionFactory(),
            )
            serverPool.applyRanking(prober.ranking(prober.probe()))
        }

        // Single network path, the same in every build variant: pinned TLS.
        val connectionFactory: ConnectionFactory = AppNetwork.connectionFactory()

        electrumClient = ElectrumClient(
            serverPool = serverPool,
            connectionFactory = connectionFactory,
        )

        subscriptionClient = ElectrumSubscriptionClient(
            serverPool = serverPool,
            connectionFactory = connectionFactory,
        )

        // The transaction cache (Room, "gaelium.db") was never fed and is
        // removed. Delete the file in case an earlier version created it.
        deleteDatabase(LEGACY_CACHE_DATABASE)
    }

    private companion object {
        /** SharedPreferences of the former persisted primary (earlier versions). */
        const val LEGACY_SERVER_POOL_PREFS = "gaelium_server_pool"

        /** Room database of the removed transaction cache (earlier versions). */
        const val LEGACY_CACHE_DATABASE = "gaelium.db"
    }
}
