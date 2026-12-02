package io.gaelium.wallet.ui.replace

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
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
 * Shown before Create / Import / Restore when a wallet already exists.
 * Nothing is replaced from here: on success, the holder issues a one-time
 * authorization and the user continues to the target screen.
 */
@Composable
fun ReplaceWalletScreen(
    target: ReplaceTarget,
    onAuthorized: () -> Unit,
    onExportBackupFirst: () -> Unit,
    onCancel: () -> Unit,
    viewModel: ReplaceWalletViewModel = viewModel(factory = ReplaceWalletViewModel.Factory),
) {
    SecureScreen()
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(state) {
        if (state is ReplaceWalletUiState.Authorized) onAuthorized()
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
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = "Replace the current wallet?",
            color = GaeliumWhite,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 20.dp),
        )

        RedWarning(
            "A wallet already exists on this phone. If you continue, it will be replaced " +
                "by the wallet you ${target.verb()}.",
        )
        if (viewModel.olderCopyWillBeReplaced) {
            Text(
                text = ReplaceWalletViewModel.OLDER_COPY_REPLACED_MESSAGE,
                color = GaeliumRed,
                fontSize = 14.sp,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            )
        }
        Spacer(modifier = Modifier.height(12.dp))

        when (val s = state) {
            ReplaceWalletUiState.Warning -> WarningChoices(
                onExportBackupFirst = onExportBackupFirst,
                onKnownPassword = viewModel::chooseKnownPassword,
                onForgotPassword = viewModel::chooseForgotPassword,
                onCancel = onCancel,
            )
            is ReplaceWalletUiState.EnterPassword -> PasswordStep(
                error = s.error,
                verifying = false,
                onSubmit = viewModel::submitCurrentPassword,
                onBack = viewModel::backToWarning,
            )
            ReplaceWalletUiState.Verifying -> PasswordStep(
                error = null,
                verifying = true,
                onSubmit = {},
                onBack = {},
            )
            is ReplaceWalletUiState.ForgotPassword -> ForgotStep(
                error = s.error,
                onSubmit = viewModel::submitConfirmationWord,
                onBack = viewModel::backToWarning,
            )
            ReplaceWalletUiState.Authorized -> CircularProgressIndicator(color = GaeliumAccent)
        }
    }
}

private fun ReplaceTarget.verb(): String = when (this) {
    ReplaceTarget.CREATE -> "create"
    ReplaceTarget.IMPORT -> "import"
    ReplaceTarget.RESTORE -> "restore"
}

@Composable
private fun RedWarning(text: String) {
    Text(
        text = text,
        color = GaeliumRed,
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, GaeliumRed, RoundedCornerShape(12.dp))
            .padding(16.dp),
    )
}

@Composable
private fun WarningChoices(
    onExportBackupFirst: () -> Unit,
    onKnownPassword: () -> Unit,
    onForgotPassword: () -> Unit,
    onCancel: () -> Unit,
) {
    Text(
        text = "If you have no backup of the current wallet, export one first.",
        color = GaeliumWhite,
        fontSize = 14.sp,
        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
    )
    PrimaryButton("Export backup first", onExportBackupFirst)
    SecondaryButton("I know my password", onKnownPassword)
    SecondaryButton("I forgot my password", onForgotPassword)
    SecondaryButton("Cancel", onCancel)
}

@Composable
private fun PasswordStep(
    error: String?,
    verifying: Boolean,
    onSubmit: (CharArray) -> Unit,
    onBack: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    PasswordTextField(
        value = password,
        onValueChange = { password = it },
        label = { Text("Current wallet password") },
        enabled = !verifying,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        colors = fieldColors(),
    )
    if (error != null) ErrorText(error)
    if (verifying) {
        CircularProgressIndicator(color = GaeliumAccent, modifier = Modifier.padding(vertical = 16.dp))
    } else {
        PrimaryButton("Confirm and continue", enabled = password.isNotEmpty()) {
            val chars = password.toCharArray()
            password = ""
            onSubmit(chars)
        }
        SecondaryButton("Back", onBack)
    }
}

@Composable
private fun ForgotStep(
    error: String?,
    onSubmit: (String) -> Unit,
    onBack: () -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    RedWarning(
        "Without its password, the current wallet cannot be opened or exported. " +
            "If it holds funds and you have no backup, they will be lost.",
    )
    Text(
        text = "A copy is kept on this phone, but it can only be opened with its password.",
        color = GaeliumWhite,
        fontSize = 14.sp,
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
    )
    Text(
        text = "Type REPLACE to confirm.",
        color = GaeliumWhite,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
    )
    OutlinedTextField(
        value = typed,
        onValueChange = { typed = it },
        label = { Text("Type REPLACE") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        colors = fieldColors(),
    )
    if (error != null) ErrorText(error)
    PrimaryButton("Replace the current wallet", enabled = typed.isNotEmpty(), danger = true) {
        onSubmit(typed)
    }
    SecondaryButton("Back", onBack)
}

@Composable
private fun ErrorText(text: String) {
    Text(
        text = text,
        color = GaeliumRed,
        fontSize = 13.sp,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
    )
}

@Composable
private fun PrimaryButton(
    label: String,
    onClick: () -> Unit,
) = PrimaryButton(label, enabled = true, danger = false, onClick = onClick)

@Composable
private fun PrimaryButton(
    label: String,
    enabled: Boolean,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val container: Color = if (danger) GaeliumRed else GaeliumAccent
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = GaeliumBlack),
    ) {
        Text(label, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 8.dp))
    }
}

@Composable
private fun SecondaryButton(label: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = GaeliumWhite),
    ) {
        Text(label, modifier = Modifier.padding(vertical = 8.dp))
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
