package io.gaelium.wallet.ui.importwallet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import io.gaelium.wallet.ui.common.MIN_PASSWORD_LENGTH
import io.gaelium.wallet.ui.common.PasswordTextField
import io.gaelium.wallet.ui.common.PreviousWalletKeptDialog
import io.gaelium.wallet.ui.common.SecureScreen
import io.gaelium.wallet.ui.navigation.Destinations
import io.gaelium.wallet.ui.scanqr.ScanQrResultKey
import io.gaelium.wallet.ui.theme.GaeliumAccent
import io.gaelium.wallet.ui.theme.GaeliumBlack
import io.gaelium.wallet.ui.theme.GaeliumGrey
import io.gaelium.wallet.ui.theme.GaeliumWhite

/**
 * Import wallet screen.
 *
 * Password and WIF handling: Compose TextField requires String (immutable
 * in JVM, cannot be zeroed). We keep local String state for the UI fields
 * and convert to CharArray on "Import" click, immediately clearing the
 * local Strings. The ViewModel zeroes all three CharArrays in a finally block.
 */
@Composable
fun ImportWalletScreen(
    onImportSuccess: () -> Unit,
    onBackToStart: () -> Unit,
    navController: NavController? = null,
    viewModel: ImportWalletViewModel = viewModel(factory = ImportWalletViewModel.Factory),
) {
    SecureScreen()
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    // On Success: if a stored wallet was replaced, first say that it is
    // kept and where to bring it back; then navigate (one-shot).
    var showPreviousKept by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        if (state is ImportWalletUiState.Success) {
            if (viewModel.previousWalletKept) showPreviousKept = true else onImportSuccess()
        }
    }
    if (showPreviousKept) {
        PreviousWalletKeptDialog(onDismiss = {
            showPreviousKept = false
            onImportSuccess()
        })
    }

    var name by remember { mutableStateOf("") }
    var wif by remember { mutableStateOf("") }
    var showWif by remember { mutableStateOf(false) }

    // Observe scanned QR result from savedStateHandle.
    if (navController != null) {
        val backStackEntry = navController.currentBackStackEntry
        LaunchedEffect(backStackEntry) {
            backStackEntry?.savedStateHandle
                ?.getStateFlow<String?>(ScanQrResultKey, null)
                ?.collect { scannedPayload ->
                    if (scannedPayload != null) {
                        wif = scannedPayload
                        backStackEntry.savedStateHandle[ScanQrResultKey] = null
                    }
                }
        }
    }

    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    val isLoading = state is ImportWalletUiState.Loading

    val formValid = name.trim().isNotEmpty()
            && wif.isNotEmpty()
            && password.length >= MIN_PASSWORD_LENGTH
            && password == confirmPassword

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = GaeliumWhite,
        unfocusedTextColor = GaeliumWhite,
        focusedBorderColor = GaeliumAccent,
        unfocusedBorderColor = GaeliumGrey,
        focusedLabelColor = GaeliumAccent,
        unfocusedLabelColor = GaeliumGrey,
        cursorColor = GaeliumAccent,
    )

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
            text = "Import a wallet",
            color = GaeliumWhite,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 32.dp),
        )

        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Wallet name") },
            singleLine = true,
            enabled = !isLoading,
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            colors = fieldColors,
        )

        // WIF field: toggle eye without peek. WIF is typically pasted in one
        // gesture, so peek-last-char adds no UX value and would briefly flash
        // the last char of the private key.
        OutlinedTextField(
            value = wif,
            onValueChange = { wif = it },
            label = { Text("Private key (WIF)") },
            singleLine = true,
            enabled = !isLoading,
            visualTransformation = if (showWif) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                Row(horizontalArrangement = Arrangement.End) {
                    if (navController != null) {
                        IconButton(onClick = { navController.navigate(Destinations.SCAN_QR) }) {
                            Icon(
                                imageVector = Icons.Filled.QrCodeScanner,
                                contentDescription = "Scan QR code",
                                tint = GaeliumGrey,
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    IconButton(onClick = { showWif = !showWif }) {
                        Icon(
                            imageVector = if (showWif) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = if (showWif) "Hide private key" else "Show private key",
                            tint = GaeliumGrey,
                        )
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            colors = fieldColors,
        )

        PasswordTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password (min 10 characters)") },
            enabled = !isLoading,
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            colors = fieldColors,
        )

        PasswordTextField(
            value = confirmPassword,
            onValueChange = { confirmPassword = it },
            label = { Text("Confirm password") },
            enabled = !isLoading,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            colors = fieldColors,
        )

        Text(
            text = "Your password cannot be recovered. Write it down somewhere safe.",
            color = GaeliumGrey,
            fontSize = 12.sp,
            fontStyle = FontStyle.Italic,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
        )

        // Error message from VM.
        val error = state as? ImportWalletUiState.Error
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
                    val wifChars = wif.toCharArray()
                    val pwChars = password.toCharArray()
                    val confirmChars = confirmPassword.toCharArray()
                    wif = ""
                    password = ""
                    confirmPassword = ""
                    viewModel.import(name, wifChars, pwChars, confirmChars)
                },
                enabled = formValid,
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
                    "Import",
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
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
