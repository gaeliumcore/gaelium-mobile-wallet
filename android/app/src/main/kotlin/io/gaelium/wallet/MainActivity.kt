package io.gaelium.wallet

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.remember
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import io.gaelium.wallet.security.RootDetector
import io.gaelium.wallet.security.RootWarningGuard
import io.gaelium.wallet.ui.navigation.WalletNavGraph
import io.gaelium.wallet.ui.theme.GaeliumWalletTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        setContent {
            GaeliumWalletTheme {
                val rootCheck = remember { RootDetector(this@MainActivity) }
                RootWarningGuard(rootCheck)
                WalletNavGraph()
            }
        }
    }
}
