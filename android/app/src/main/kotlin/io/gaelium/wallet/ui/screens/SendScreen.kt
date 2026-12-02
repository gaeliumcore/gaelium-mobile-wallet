package io.gaelium.wallet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.AlertDialog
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
import androidx.compose.foundation.layout.Spacer
import io.gaelium.wallet.ui.theme.GaeliumRed
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import io.gaelium.wallet.ui.navigation.Destinations
import io.gaelium.wallet.ui.scanqr.ScanQrResultKey
import io.gaelium.wallet.ui.send.SendUiState
import io.gaelium.wallet.ui.send.SendViewModel
import io.gaelium.wallet.ui.theme.GaeliumAccent
import io.gaelium.wallet.ui.theme.GaeliumBlack
import io.gaelium.wallet.ui.theme.GaeliumGrey
import io.gaelium.wallet.ui.theme.GaeliumWhite

@Composable
fun SendScreen(
    onBack: () -> Unit,
    navController: NavController? = null,
    viewModel: SendViewModel = viewModel(factory = SendViewModel.Factory),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    // Observe scanned QR result from savedStateHandle.
    if (navController != null) {
        val backStackEntry = navController.currentBackStackEntry
        LaunchedEffect(backStackEntry) {
            backStackEntry?.savedStateHandle
                ?.getStateFlow<String?>(ScanQrResultKey, null)
                ?.collect { scannedPayload ->
                    if (scannedPayload != null) {
                        viewModel.onAddressScanned(scannedPayload)
                        backStackEntry.savedStateHandle[ScanQrResultKey] = null
                    }
                }
        }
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
    ) {
        Text(
            text = "Send",
            color = GaeliumWhite,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 16.dp, bottom = 24.dp),
        )

        Text(
            text = "Available to send: ${io.gaelium.wallet.util.GaelFormatter.formatGaelAdaptive(state.availableSats)} GAEL",
            color = GaeliumGrey,
            fontSize = 13.sp,
            modifier = Modifier.padding(bottom = if (state.pendingSats != 0L || state.maturingSats != 0L) 4.dp else 24.dp),
        )
        state.balanceError?.let { message ->
            Text(
                text = message,
                color = GaeliumGrey,
                fontSize = 13.sp,
                modifier = Modifier.padding(bottom = 16.dp),
            )
        }
        if (state.pendingSats != 0L) {
            Text(
                text = "Pending: ${io.gaelium.wallet.util.GaelFormatter.formatGaelAdaptive(state.pendingSats)} GAEL",
                color = GaeliumGrey,
                fontSize = 13.sp,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        if (state.maturingSats != 0L) {
            Text(
                text = "Maturing: ${io.gaelium.wallet.util.GaelFormatter.formatGaelAdaptive(state.maturingSats)} GAEL",
                color = GaeliumGrey,
                fontSize = 13.sp,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        if (state.pendingSats != 0L || state.maturingSats != 0L) {
            Spacer(modifier = Modifier.padding(bottom = 16.dp))
        }

        OutlinedTextField(
            value = state.recipient,
            onValueChange = viewModel::onRecipientChange,
            label = { Text("Recipient address") },
            // The whole address must stay visible so that its start AND its end
            // can be checked before sending: it wraps instead of scrolling
            // sideways (a single-line field showed only part of it).
            singleLine = false,
            minLines = 1,
            maxLines = 3,
            textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace),
            trailingIcon = if (navController != null) {
                {
                    IconButton(onClick = { navController.navigate(Destinations.SCAN_QR) }) {
                        Icon(
                            imageVector = Icons.Filled.QrCodeScanner,
                            contentDescription = "Scan QR code",
                            tint = GaeliumGrey,
                        )
                    }
                }
            } else null,
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            colors = fieldColors(),
        )

        OutlinedTextField(
            value = state.amountText,
            onValueChange = viewModel::onAmountChange,
            label = { Text("Amount (GAEL)") },
            singleLine = true,
            trailingIcon = {
                TextButton(onClick = viewModel::onMaxClicked, enabled = state.availableSats > 0) {
                    Text("Max", color = GaeliumAccent, fontWeight = FontWeight.SemiBold)
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            colors = fieldColors(),
        )

        val validation = state.validation
        if (validation is SendUiState.Validation.Invalid) {
            Text(
                text = validation.message,
                color = GaeliumWhite,
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            )
        } else {
            Text(
                text = " ",
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            )
        }

        state.maxInfo?.let { info ->
            Text(
                text = info,
                color = GaeliumGrey,
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
        }

        Text(
            text = "The exact network fee is shown before you confirm.",
            color = GaeliumGrey,
            fontSize = 11.sp,
            modifier = Modifier.padding(bottom = 24.dp),
        )

        Button(
            onClick = viewModel::onContinueClicked,
            enabled = state.canContinue,
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = GaeliumAccent,
                contentColor = GaeliumBlack,
            ),
        ) {
            Text(
                "Send",
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }

        Button(
            onClick = onBack,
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

    // The transaction is built before the dialog; the dialog shows ITS
    // numbers and Confirm sends exactly it.
    when (val c = state.confirmation) {
        SendUiState.Confirmation.None -> Unit
        SendUiState.Confirmation.Preparing -> PreparingDialog(onCancel = viewModel::onConfirmDismissed)
        is SendUiState.Confirmation.Ready -> ConfirmSendDialog(
            ready = c,
            onDismiss = viewModel::onConfirmDismissed,
            onConfirm = viewModel::onConfirmClicked,
        )
        is SendUiState.Confirmation.Refused -> CannotSendDialog(c.message, viewModel::onConfirmDismissed)
    }

    // Broadcast lifecycle overlays
    when (val bc = state.broadcastState) {
        SendUiState.BroadcastState.InProgress -> BroadcastingDialog()
        is SendUiState.BroadcastState.Success -> SuccessDialog(bc.txid, viewModel::onResultDismissed)
        is SendUiState.BroadcastState.Failed -> FailureDialog(bc.message, viewModel::onResultDismissed)
        SendUiState.BroadcastState.Idle -> Unit
    }
}

@Composable
private fun PreparingDialog(onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Preparing transaction", color = GaeliumWhite) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                CircularProgressIndicator(color = GaeliumAccent)
                Text(
                    "Checking your coins and computing the exact fee.",
                    color = GaeliumGrey,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onCancel) { Text("Cancel", color = GaeliumGrey) }
        },
        containerColor = GaeliumBlack,
    )
}

@Composable
private fun ConfirmSendDialog(
    ready: SendUiState.Confirmation.Ready,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val plan = ready.plan
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Confirm transaction", color = GaeliumWhite) },
        text = {
            Column {
                // From two accounts on: the account spent from.
                io.gaelium.wallet.ui.accounts.fromAccountName(plan)?.let { DialogRow("From:", it) }
                DialogRow("To:", plan.recipient.toString(), mono = true)
                DialogRow("Amount:", "${io.gaelium.wallet.util.GaelFormatter.formatGaelFull(plan.amountSats)} GAEL")
                DialogRow("Network fee:", "${io.gaelium.wallet.util.GaelFormatter.formatGaelFull(plan.feeSats)} GAEL")
                DialogRow("Total debit:", "${io.gaelium.wallet.util.GaelFormatter.formatGaelFull(plan.totalDebitSats)} GAEL")
                ready.warning?.let { warning ->
                    Text(
                        text = warning,
                        color = GaeliumRed,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = GaeliumAccent,
                    contentColor = GaeliumBlack,
                ),
            ) {
                Text("Confirm", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = GaeliumGrey)
            }
        },
        containerColor = GaeliumBlack,
    )
}

/** Build failure or fee above the limit: an explanation, and no Confirm. */
@Composable
private fun CannotSendDialog(message: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cannot send", color = GaeliumWhite) },
        text = { Text(message, color = GaeliumWhite) },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("OK", color = GaeliumAccent) }
        },
        containerColor = GaeliumBlack,
    )
}

@Composable
private fun BroadcastingDialog() {
    AlertDialog(
        onDismissRequest = { /* Not dismissible during broadcast */ },
        title = { Text("Broadcasting", color = GaeliumWhite) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                CircularProgressIndicator(color = GaeliumAccent)
                Text(
                    "Sending transaction to the network...",
                    color = GaeliumGrey,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        },
        confirmButton = {},
        containerColor = GaeliumBlack,
    )
}

@Composable
private fun SuccessDialog(txid: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Transaction sent", color = GaeliumWhite) },
        text = {
            Column {
                Text(
                    "Broadcast succeeded.",
                    color = GaeliumWhite,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                Text(
                    "Transaction ID:",
                    color = GaeliumGrey,
                    fontSize = 11.sp,
                )
                Text(
                    text = txid,
                    color = GaeliumWhite,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(
                    containerColor = GaeliumAccent,
                    contentColor = GaeliumBlack,
                ),
            ) {
                Text("OK", fontWeight = FontWeight.SemiBold)
            }
        },
        containerColor = GaeliumBlack,
    )
}

@Composable
private fun FailureDialog(message: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Broadcast failed", color = GaeliumWhite) },
        text = {
            Column {
                Text(
                    message,
                    color = GaeliumWhite,
                    fontSize = 13.sp,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(
                    containerColor = GaeliumAccent,
                    contentColor = GaeliumBlack,
                ),
            ) {
                Text("OK", fontWeight = FontWeight.SemiBold)
            }
        },
        containerColor = GaeliumBlack,
    )
}

@Composable
private fun DialogRow(label: String, value: String, mono: Boolean = false) {
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        Text(
            text = label,
            color = GaeliumGrey,
            fontSize = 11.sp,
        )
        Text(
            text = value,
            color = GaeliumWhite,
            fontSize = 13.sp,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
        )
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = GaeliumWhite,
    unfocusedTextColor = GaeliumWhite,
    focusedBorderColor = GaeliumAccent,
    unfocusedBorderColor = GaeliumGrey,
    focusedLabelColor = GaeliumAccent,
    unfocusedLabelColor = GaeliumGrey,
    cursorColor = GaeliumAccent,
)
