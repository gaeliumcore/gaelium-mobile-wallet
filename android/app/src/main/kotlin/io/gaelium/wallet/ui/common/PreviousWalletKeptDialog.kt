package io.gaelium.wallet.ui.common

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import io.gaelium.wallet.ui.theme.GaeliumAccent
import io.gaelium.wallet.ui.theme.GaeliumBlack
import io.gaelium.wallet.ui.theme.GaeliumWhite

/** Shown after a wallet was replaced: the previous one is kept on the phone. */
@Composable
fun PreviousWalletKeptDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Wallet replaced", color = GaeliumWhite) },
        text = {
            Text(
                "Your previous wallet is kept on this phone. " +
                    "You can bring it back in Settings > Restore previous wallet.",
                color = GaeliumWhite,
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("OK", color = GaeliumAccent) }
        },
        containerColor = GaeliumBlack,
    )
}
