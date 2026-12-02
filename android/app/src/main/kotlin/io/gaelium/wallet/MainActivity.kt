package io.gaelium.wallet

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.runtime.remember
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import io.gaelium.wallet.security.RootDetector
import io.gaelium.wallet.security.RootWarningGuard
import io.gaelium.wallet.ui.navigation.WalletNavGraph
import io.gaelium.wallet.ui.theme.GaeliumWalletTheme

/**
 * A FragmentActivity (itself a ComponentActivity, so Compose is unchanged)
 * because androidx.biometric's BiometricPrompt is hosted by one.
 */
class MainActivity : FragmentActivity() {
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
