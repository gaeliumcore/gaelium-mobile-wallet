package io.gaelium.wallet.security

import android.content.Context
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import io.gaelium.wallet.ui.theme.GaeliumAccent

private const val PREFS_NAME = "gaelium_security"
private const val KEY_ROOT_WARNING_ACK = "root_warning_acknowledged"

@Composable
fun RootWarningGuard(rootCheck: RootCheck) {
    val context = LocalContext.current
    var showDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_ROOT_WARNING_ACK, false) && rootCheck.isRooted()) {
            showDialog = true
        }
    }

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { /* blocked: must tap button */ },
            title = {
                Text("Rooted device detected", fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    "Your device appears to have root access. " +
                        "This may compromise the security of your private keys. " +
                        "You can continue using Gaelium Wallet but you do so at your own risk.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                            .edit()
                            .putBoolean(KEY_ROOT_WARNING_ACK, true)
                            .apply()
                        showDialog = false
                    },
                ) {
                    Text("I accept the risk", color = GaeliumAccent)
                }
            },
        )
    }
}
