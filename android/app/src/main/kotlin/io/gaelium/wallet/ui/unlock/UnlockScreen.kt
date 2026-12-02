package io.gaelium.wallet.ui.unlock

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.gaelium.wallet.ui.common.PasswordTextField
import io.gaelium.wallet.ui.common.SecureScreen
import io.gaelium.wallet.ui.theme.GaeliumAccent
import io.gaelium.wallet.ui.theme.GaeliumBlack
import io.gaelium.wallet.ui.theme.GaeliumGrey
import io.gaelium.wallet.ui.theme.GaeliumRed
import io.gaelium.wallet.ui.theme.GaeliumWhite

/**
 * Unlock screen wired to [UnlockViewModel].
 *
 * Password handling: Compose TextField requires String, which is immutable
 * in the JVM and cannot be zeroed. We use a local String state for the UI
 * field, but on "Unlock" click we immediately convert to CharArray, pass it
 * to the ViewModel (which zeroes it in a finally block), and clear the
 * local String by resetting it to "".
 */
@Composable
fun UnlockScreen(
    onUnlockSuccess: () -> Unit,
    onBackToStart: () -> Unit,
    onRestoreFromBackup: () -> Unit = {},
    viewModel: UnlockViewModel = viewModel(factory = UnlockViewModel.Factory),
) {
    SecureScreen()
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    // Navigate to Home on Success (one-shot).
    LaunchedEffect(state) {
        if (state is UnlockUiState.Success) {
            onUnlockSuccess()
        }
    }

    var password by remember { mutableStateOf("") }
    val isLoading = state is UnlockUiState.Loading

    // Biometric unlock: the prompt opens by itself when the option is on;
    // a button reopens it; the password field always stays.
    val activity = androidx.compose.ui.platform.LocalContext.current as? androidx.fragment.app.FragmentActivity
    val authenticator = remember(activity) {
        activity?.let { io.gaelium.wallet.security.biometric.AndroidBiometricAuthenticator(it) }
    }
    val biometricState = viewModel.biometricState?.collectAsStateWithLifecycle()?.value
    val offerBiometrics = authenticator != null && biometricState?.enabled == true && biometricState.available
    LaunchedEffect(authenticator) {
        if (authenticator != null && viewModel.canUseBiometrics()) viewModel.unlockWithBiometrics(authenticator)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GaeliumBlack)
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top,
    ) {
        Spacer(modifier = Modifier.height(32.dp))

        Text(
            text = "Unlock wallet",
            color = GaeliumWhite,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 32.dp),
        )

        PasswordTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            enabled = !isLoading,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = GaeliumWhite,
                unfocusedTextColor = GaeliumWhite,
                focusedBorderColor = GaeliumAccent,
                unfocusedBorderColor = GaeliumGrey,
                focusedLabelColor = GaeliumAccent,
                unfocusedLabelColor = GaeliumGrey,
                cursorColor = GaeliumAccent,
            ),
        )

        // Under the password field, the existing restore path ("Replace the current wallet?").
        androidx.compose.material3.TextButton(
            onClick = onRestoreFromBackup,
            enabled = !isLoading,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        ) {
            Text(FORGOT_PASSWORD_LINK, color = GaeliumAccent, fontSize = 13.sp)
        }

        biometricState?.notice?.let { notice ->
            Text(
                text = notice,
                color = GaeliumAccent,
                fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
        }

        // Damaged file: not a password problem, point to a backup.
        if (state is UnlockUiState.Corrupted) {
            Text(
                text = CORRUPTED_WALLET_MESSAGE,
                color = GaeliumRed,
                fontSize = 13.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
            )
            OutlinedButton(
                onClick = onRestoreFromBackup,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = GaeliumWhite),
            ) {
                Text("Restore from backup", modifier = Modifier.padding(vertical = 8.dp))
            }
        }

        // Error message below the field.
        val error = state as? UnlockUiState.Error
        if (error != null) {
            Text(
                text = error.message,
                color = GaeliumAccent,
                fontSize = 13.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
            )
        }

        if (isLoading) {
            CircularProgressIndicator(
                color = GaeliumAccent,
                modifier = Modifier.padding(vertical = 16.dp),
            )
        } else {
            Button(
                onClick = {
                    val chars = password.toCharArray()
                    password = "" // Clear local String immediately.
                    viewModel.unlock(chars)
                },
                enabled = password.isNotEmpty(),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GaeliumAccent,
                    contentColor = GaeliumBlack,
                ),
            ) {
                Text(
                    "Unlock",
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }

        if (offerBiometrics && !isLoading && authenticator != null) {
            OutlinedButton(
                onClick = { viewModel.unlockWithBiometrics(authenticator) },
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = GaeliumAccent),
            ) {
                Text("Use biometrics", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 8.dp))
            }
        }

        Button(
            onClick = onBackToStart,
            enabled = !isLoading,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = GaeliumAccent,
                contentColor = GaeliumBlack,
            ),
        ) {
            Text(
                "Back",
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
    }
}

internal const val FORGOT_PASSWORD_LINK = "Forgot your password? Restore from backup"

internal const val CORRUPTED_WALLET_MESSAGE =
    "This wallet file is damaged and cannot be opened. This is not a password problem. " +
        "You can restore a backup instead."
