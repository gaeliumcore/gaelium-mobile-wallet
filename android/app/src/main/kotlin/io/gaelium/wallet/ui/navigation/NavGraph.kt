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
import io.gaelium.wallet.ui.txdetail.TxDetailScreen
import io.gaelium.wallet.ui.txdetail.TxDetailViewModel
import io.gaelium.wallet.ui.unlock.UnlockScreen
import androidx.navigation.NavType
import androidx.navigation.navArgument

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
}

/**
 * Root navigation graph for the Gaelium Wallet.
 *
 * Starts at "boot" which resolves whether to show Splash (no wallet) or
 * Unlock (wallet exists on disk). Home/Receive/Send are reachable once
 * the wallet is unlocked (wired in blocs 11.2-11.4).
 */
@Composable
fun WalletNavGraph() {
    val navController = rememberNavController()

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
            val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as GaeliumApplication
            val hasPersisted = remember { app.walletStateHolder.hasPersisted() }
            SplashScreen(
                onCreateWallet = { navController.navigate(Destinations.CREATE) },
                onImportWallet = { navController.navigate(Destinations.IMPORT) },
                onRestoreFromBackup = { navController.navigate(Destinations.RESTORE) },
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
