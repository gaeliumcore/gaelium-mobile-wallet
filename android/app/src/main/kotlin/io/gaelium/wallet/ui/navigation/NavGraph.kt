package io.gaelium.wallet.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.ui.screens.HomeScreen
import io.gaelium.wallet.ui.screens.ReceiveScreen
import io.gaelium.wallet.ui.screens.SendScreen
import io.gaelium.wallet.ui.splash.SplashDecision
import io.gaelium.wallet.ui.splash.SplashScreen
import io.gaelium.wallet.ui.splash.SplashViewModel
import io.gaelium.wallet.ui.theme.GaeliumAccent
import io.gaelium.wallet.ui.theme.GaeliumBlack
import io.gaelium.wallet.ui.create.CreateWalletScreen
import io.gaelium.wallet.ui.importwallet.ImportWalletScreen
import io.gaelium.wallet.ui.restore.RestoreWalletScreen
import io.gaelium.wallet.ui.history.HistoryScreen
import io.gaelium.wallet.ui.scanqr.ScanQrScreen
import io.gaelium.wallet.ui.settings.SettingsScreen
import io.gaelium.wallet.ui.showkey.ShowPrivateKeyScreen
import io.gaelium.wallet.ui.showkey.ShowPrivateKeyViewModel
import io.gaelium.wallet.ui.txdetail.TxDetailScreen
import io.gaelium.wallet.ui.txdetail.TxDetailViewModel
import io.gaelium.wallet.ui.unlock.UnlockScreen
import io.gaelium.wallet.ui.replace.ReplaceTarget
import io.gaelium.wallet.ui.replace.ReplaceWalletScreen
import androidx.navigation.NavType
import androidx.navigation.navArgument
import io.gaelium.wallet.ui.accounts.AccountsScreen
import io.gaelium.wallet.ui.accounts.AddAccountMode
import io.gaelium.wallet.ui.accounts.AddAccountScreen
import io.gaelium.wallet.ui.accounts.AddAccountViewModel

/** All named destinations of the app. */
object Destinations {
    const val BOOT = "boot"
    const val SPLASH = "splash"
    const val UNLOCK = "unlock"
    const val HOME = "home"
    const val RECEIVE = "receive"
    const val CREATE = "create"
    const val IMPORT = "import"
    const val SEND = "send"
    const val SETTINGS = "settings"
    const val RESTORE = "restore"
    const val SHOW_KEY = "show_key"
    const val SCAN_QR = "scanqr"
    const val HISTORY = "history"
    const val TX_DETAIL = "tx_detail/{txid}"

    /** Replacement screen, shown before create / import / restore when a wallet exists. */
    const val REPLACE = "replace/{target}"
    fun replace(target: ReplaceTarget) = "replace/${target.routeName}"

    /** Unlock, then open Settings (used by "Export backup first"). */
    const val UNLOCK_THEN_SETTINGS = "unlock_then_settings"

    /** Settings > Accounts. */
    const val ACCOUNTS = "accounts"

    /** Add an account to the open wallet. Never a replacement. */
    const val ADD_ACCOUNT = "add_account/{mode}"
    fun addAccount(mode: AddAccountMode) = "add_account/${mode.routeName}"

    /** The private key of ONE account, named by its index (delete warning). */
    const val SHOW_ACCOUNT_KEY = "show_account_key/{account}"
    fun showAccountKey(index: Int) = "show_account_key/$index"
}

/**
 * Root navigation graph for the Gaelium Wallet.
 *
 * Starts at "boot" which resolves whether to show Splash (no wallet) or
 * Unlock (wallet exists on disk). Home/Receive/Send are reachable once
 * the wallet is unlocked (wired in blocs 11.2-11.4).
 */
/**
 * From the unlock screen, "Restore from backup" (damaged file) and "Forgot
 * your password? Restore from backup" go to the existing restore
 * path: first "Replace the current wallet?", then the restore screen.
 */
internal val UNLOCK_RESTORE_ROUTE: String = Destinations.replace(ReplaceTarget.RESTORE)

/** Where the replace screen leads once the replacement is authorized. */
internal fun routeAfterReplace(target: ReplaceTarget): String = when (target) {
    ReplaceTarget.CREATE -> Destinations.CREATE
    ReplaceTarget.IMPORT -> Destinations.IMPORT
    ReplaceTarget.RESTORE -> Destinations.RESTORE
}

@Composable
fun WalletNavGraph() {
    val navController = rememberNavController()
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as GaeliumApplication

    // Any lock (automatic after inactivity, Settings, previous-wallet
    // restore) leads back to the unlock screen from every open-wallet screen.
    LaunchedEffect(Unit) {
        app.walletStateHolder.state.collect { walletState ->
            val target = lockRedirectTarget(navController.currentDestination?.route, walletState)
            if (target != null) {
                navController.navigate(target) {
                    popUpTo(0) { inclusive = true }
                }
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = Destinations.BOOT,
    ) {
        composable(Destinations.BOOT) {
            val vm: SplashViewModel = viewModel(factory = SplashViewModel.Factory)
            val decision by vm.decision.collectAsStateWithLifecycle()

            LaunchedEffect(decision) {
                val target = when (decision) {
                    SplashDecision.GoToSplash -> Destinations.SPLASH
                    SplashDecision.GoToUnlock -> Destinations.UNLOCK
                    null -> return@LaunchedEffect
                }
                navController.navigate(target) {
                    popUpTo(Destinations.BOOT) { inclusive = true }
                }
            }

            // Brief loading screen while decision resolves.
            Box(
                modifier = Modifier.fillMaxSize().background(GaeliumBlack),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(color = GaeliumAccent)
            }
        }

        composable(Destinations.SPLASH) {
            val hasPersisted = remember { app.walletStateHolder.hasPersisted() }
            // With a wallet on the phone, every action that would replace it
            // goes through the replacement screen first (splashActionRoute).
            fun go(target: ReplaceTarget) {
                navController.navigate(splashActionRoute(hasPersisted, target))
            }
            SplashScreen(
                onCreateWallet = { go(ReplaceTarget.CREATE) },
                onImportWallet = { go(ReplaceTarget.IMPORT) },
                onRestoreFromBackup = { go(ReplaceTarget.RESTORE) },
                onOpenWallet = if (hasPersisted) {
                    {
                        navController.navigate(Destinations.UNLOCK) {
                            popUpTo(Destinations.SPLASH) { inclusive = true }
                        }
                    }
                } else null,
            )
        }

        composable(Destinations.CREATE) {
            CreateWalletScreen(
                onCreateSuccess = {
                    navController.navigate(Destinations.HOME) {
                        popUpTo(0) { inclusive = true }
                    }
                },
                onBackToStart = { navController.popBackStack() },
            )
        }

        composable(Destinations.IMPORT) {
            ImportWalletScreen(
                onImportSuccess = {
                    navController.navigate(Destinations.HOME) {
                        popUpTo(0) { inclusive = true }
                    }
                },
                onBackToStart = { navController.popBackStack() },
                navController = navController,
            )
        }

        composable(Destinations.RESTORE) {
            RestoreWalletScreen(
                onBack = { navController.popBackStack() },
                onRestoreSuccess = {
                    navController.navigate(Destinations.HOME) {
                        popUpTo(0) { inclusive = true }
                    }
                },
            )
        }

        composable(Destinations.UNLOCK) {
            UnlockScreen(
                onUnlockSuccess = {
                    navController.navigate(Destinations.HOME) {
                        popUpTo(0) { inclusive = true }
                    }
                },
                onBackToStart = {
                    navController.navigate(Destinations.SPLASH) {
                        popUpTo(0) { inclusive = true }
                    }
                },
                onRestoreFromBackup = {
                    navController.navigate(UNLOCK_RESTORE_ROUTE)
                },
            )
        }

        composable(Destinations.UNLOCK_THEN_SETTINGS) {
            UnlockScreen(
                onUnlockSuccess = {
                    navController.navigate(Destinations.HOME) {
                        popUpTo(0) { inclusive = true }
                    }
                    navController.navigate(Destinations.SETTINGS)
                },
                onBackToStart = { navController.popBackStack() },
                onRestoreFromBackup = {
                    navController.navigate(UNLOCK_RESTORE_ROUTE)
                },
            )
        }

        composable(
            route = Destinations.REPLACE,
            arguments = listOf(navArgument("target") { type = NavType.StringType }),
        ) { backStackEntry ->
            val target = ReplaceTarget.fromRouteName(backStackEntry.arguments?.getString("target"))
                ?: return@composable
            val next = routeAfterReplace(target)
            ReplaceWalletScreen(
                target = target,
                onAuthorized = {
                    navController.navigate(next) {
                        popUpTo(Destinations.REPLACE) { inclusive = true }
                    }
                },
                onExportBackupFirst = { navController.navigate(Destinations.UNLOCK_THEN_SETTINGS) },
                onCancel = { navController.popBackStack() },
            )
        }

        composable(Destinations.HOME) {
            HomeScreen(
                onNavigateToReceive = { navController.navigate(Destinations.RECEIVE) },
                onNavigateToSend = { navController.navigate(Destinations.SEND) },
                onNavigateToSettings = { navController.navigate(Destinations.SETTINGS) },
                onNavigateToHistory = { navController.navigate(Destinations.HISTORY) },
                onNavigateToTxDetail = { txid -> navController.navigate("tx_detail/$txid") },
            )
        }

        composable(Destinations.RECEIVE) {
            ReceiveScreen(onBack = { navController.popBackStack() })
        }

        composable(Destinations.SEND) {
            SendScreen(
                onBack = { navController.popBackStack() },
                navController = navController,
            )
        }

        composable(Destinations.SETTINGS) {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onLockAndNavigate = {
                    navController.navigate(Destinations.UNLOCK) {
                        popUpTo(0) { inclusive = true }
                    }
                },
                onShowPrivateKey = { navController.navigate(Destinations.SHOW_KEY) },
                onAccounts = { navController.navigate(Destinations.ACCOUNTS) },
            )
        }

        // Accounts. No route from here leads to REPLACE, CREATE,
        // IMPORT or RESTORE: an account is only ever ADDED.
        composable(Destinations.ACCOUNTS) {
            AccountsScreen(
                onBack = { navController.popBackStack() },
                onAddAccount = { mode -> navController.navigate(Destinations.addAccount(mode)) },
                onShowAccountKey = { index -> navController.navigate(Destinations.showAccountKey(index)) },
            )
        }

        composable(
            route = Destinations.SHOW_ACCOUNT_KEY,
            arguments = listOf(navArgument("account") { type = NavType.IntType }),
        ) { backStackEntry ->
            val account = backStackEntry.arguments?.getInt("account") ?: return@composable
            ShowPrivateKeyScreen(
                onBack = { navController.popBackStack() },
                viewModel = viewModel(factory = ShowPrivateKeyViewModel.factory(account)),
            )
        }

        composable(
            route = Destinations.ADD_ACCOUNT,
            arguments = listOf(navArgument("mode") { type = NavType.StringType }),
        ) { backStackEntry ->
            val mode = AddAccountMode.fromRouteName(backStackEntry.arguments?.getString("mode"))
                ?: return@composable
            val vm: AddAccountViewModel = viewModel(factory = AddAccountViewModel.factory(mode))
            AddAccountScreen(
                viewModel = vm,
                onAdded = { navController.popBackStack() },
                onBack = { navController.popBackStack() },
                navController = navController,
            )
        }

        composable(Destinations.SHOW_KEY) {
            ShowPrivateKeyScreen(
                onBack = { navController.popBackStack() },
            )
        }

        composable(Destinations.SCAN_QR) {
            ScanQrScreen(navController = navController)
        }

        composable(Destinations.HISTORY) {
            HistoryScreen(
                onBack = { navController.popBackStack() },
                onNavigateToTxDetail = { txid -> navController.navigate("tx_detail/$txid") },
            )
        }

        composable(
            route = Destinations.TX_DETAIL,
            arguments = listOf(navArgument("txid") { type = NavType.StringType }),
        ) { backStackEntry ->
            val txid = backStackEntry.arguments?.getString("txid") ?: return@composable
            val vm: TxDetailViewModel = viewModel(factory = TxDetailViewModel.factory(txid))
            TxDetailScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() },
            )
        }
    }
}
