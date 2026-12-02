package io.gaelium.wallet.ui.accounts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import io.gaelium.wallet.ui.common.PasswordTextField
import io.gaelium.wallet.ui.common.SecureScreen
import io.gaelium.wallet.ui.navigation.Destinations
import io.gaelium.wallet.ui.scanqr.ScanQrResultKey
import io.gaelium.wallet.ui.theme.GaeliumAccent
import io.gaelium.wallet.ui.theme.GaeliumBlack
import io.gaelium.wallet.ui.theme.GaeliumGrey
import io.gaelium.wallet.ui.theme.GaeliumWhite

/** Title of the add-account screen. */
fun addAccountTitle(mode: AddAccountMode): String = when (mode) {
    AddAccountMode.CREATE -> "Create new account"
    AddAccountMode.IMPORT -> "Import private key"
}

/** Explanation under the title: the account is ADDED, nothing is replaced. */
fun addAccountExplanation(mode: AddAccountMode): String = when (mode) {
    AddAccountMode.CREATE ->
        "A new key is created and added to this wallet as a new account. Your other accounts stay as they are."
    AddAccountMode.IMPORT ->
        "The key is added to this wallet as a new account. Your other accounts stay as they are."
}

/**
 * Settings > Accounts > Add account. A screen of its own, apart
 * from the "Import a wallet" screen of the start screen: it asks for the
 * password of THIS wallet (no new password) and only adds an account.
 */
@Composable
fun AddAccountScreen(
    viewModel: AddAccountViewModel,
    onAdded: () -> Unit,
    onBack: () -> Unit,
    navController: NavController? = null,
) {
    SecureScreen()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val mode = viewModel.mode

    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(state) {
        val added = state as? AddAccountUiState.Added ?: return@LaunchedEffect
        android.widget.Toast.makeText(context, addedAccountMessage(added.name), android.widget.Toast.LENGTH_SHORT).show()
        onAdded()
    }

    var name by remember { mutableStateOf(viewModel.suggestedName) }
    var wif by remember { mutableStateOf("") }
    var showWif by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    val working = state is AddAccountUiState.Working

    if (navController != null && mode == AddAccountMode.IMPORT) {
        val backStackEntry = navController.currentBackStackEntry
        LaunchedEffect(backStackEntry) {
            backStackEntry?.savedStateHandle
                ?.getStateFlow<String?>(ScanQrResultKey, null)
                ?.collect { scanned ->
                    if (scanned != null) {
                        wif = normalizeWifInput(scanned)
                        backStackEntry.savedStateHandle[ScanQrResultKey] = null
                    }
                }
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = GaeliumWhite,
        unfocusedTextColor = GaeliumWhite,
        focusedBorderColor = GaeliumAccent,
        unfocusedBorderColor = GaeliumGrey,
        focusedLabelColor = GaeliumAccent,
        unfocusedLabelColor = GaeliumGrey,
        cursorColor = GaeliumAccent,
    )
    val formValid = password.isNotEmpty() && (mode == AddAccountMode.CREATE || wif.isNotBlank())

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GaeliumBlack)
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(modifier = Modifier.height(32.dp))
        Text(
            text = addAccountTitle(mode),
            color = GaeliumWhite,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        Text(
            text = addAccountExplanation(mode),
            color = GaeliumGrey,
            fontSize = 13.sp,
            modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
        )

        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Account name (optional)") },
            singleLine = true,
            enabled = !working,
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            colors = fieldColors,
        )

        if (mode == AddAccountMode.IMPORT) {
            OutlinedTextField(
                value = wif,
                onValueChange = { wif = it },
                label = { Text("Private key (WIF)") },
                singleLine = true,
                enabled = !working,
                visualTransformation = if (showWif) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    Row(horizontalArrangement = Arrangement.End) {
                        if (navController != null) {
                            IconButton(onClick = { navController.navigate(Destinations.SCAN_QR) }) {
                                Icon(Icons.Filled.QrCodeScanner, contentDescription = "Scan QR code", tint = GaeliumGrey)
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
        }

        PasswordTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Wallet password") },
            enabled = !working,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            colors = fieldColors,
        )

        (state as? AddAccountUiState.Error)?.let { error ->
            Text(
                text = error.message,
                color = GaeliumAccent,
                fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
        }

        if (working) {
            CircularProgressIndicator(color = GaeliumAccent, modifier = Modifier.padding(vertical = 16.dp))
        } else {
            Button(
                onClick = {
                    val wifChars = normalizeWifInput(wif).toCharArray()
                    val pwChars = password.toCharArray()
                    wif = ""
                    password = ""
                    viewModel.add(name, wifChars, pwChars)
                },
                enabled = formValid,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = GaeliumAccent, contentColor = GaeliumBlack),
            ) {
                Text("Add account", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 8.dp))
            }
        }

        TextButton(
            onClick = onBack,
            enabled = !working,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        ) {
            Text("Cancel", color = GaeliumGrey)
        }
    }
}
