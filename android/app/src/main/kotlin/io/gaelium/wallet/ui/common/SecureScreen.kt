package io.gaelium.wallet.ui.common

import android.app.Activity
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext

/**
 * Sets [WindowManager.LayoutParams.FLAG_SECURE] while this composable is in
 * the composition. This blocks screenshots, screen recording, and the recent
 * apps preview for the current window.
 *
 * The flag is cleared when the composable leaves the composition, so it only
 * affects screens that explicitly opt in.
 */
@Composable
fun SecureScreen() {
    val activity = (LocalContext.current as? Activity) ?: return
    DisposableEffect(Unit) {
        activity.window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        onDispose {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
