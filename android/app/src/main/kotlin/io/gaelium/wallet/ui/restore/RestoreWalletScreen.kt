package io.gaelium.wallet.ui.restore

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.gaelium.wallet.ui.common.PasswordTextField
import io.gaelium.wallet.ui.common.PreviousWalletKeptDialog
import io.gaelium.wallet.ui.common.SecureScreen
import io.gaelium.wallet.ui.theme.GaeliumAccent
import io.gaelium.wallet.ui.theme.GaeliumBlack
import io.gaelium.wallet.ui.theme.GaeliumGrey
import io.gaelium.wallet.ui.theme.GaeliumWhite

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RestoreWalletScreen(
    onBack: () -> Unit,
    onRestoreSuccess: () -> Unit,
    viewModel: RestoreWalletViewModel = viewModel(factory = RestoreWalletViewModel.Factory),
) {
    SecureScreen()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // On Success: if a stored wallet was replaced, first say that it is
    // kept and where to bring it back; then navigate (one-shot).
    var showPreviousKept by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        if (state is RestoreWalletUiState.Success) {
            if (viewModel.previousWalletKept) showPreviousKept = true else onRestoreSuccess()
        }
    }
    if (showPreviousKept) {
        PreviousWalletKeptDialog(onDismiss = {
            showPreviousKept = false
            onRestoreSuccess()
        })
    }

    val fileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            val inputStream = context.contentResolver.openInputStream(uri)
            if (inputStream != null) {
                // Bounded read: a file above 1 MiB is not a backup.
                val json = inputStream.use { io.gaelium.wallet.backup.WalletBackupService.readBackupText(it) }
                if (json != null) viewModel.onFileSelected(json) else viewModel.onFileUnreadable()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GaeliumBlack),
    ) {
        TopAppBar(
            title = { Text("Restore from backup", color = GaeliumWhite) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = GaeliumWhite,
                    )
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = GaeliumBlack,
            ),
        )

        when (val s = state) {
            RestoreWalletUiState.AwaitingFile -> AwaitingFileContent(
                onChooseFile = { fileLauncher.launch(arrayOf("*/*")) },
            )
            is RestoreWalletUiState.FileLoaded -> FileLoadedContent(
                walletName = s.walletName,
                exportedAt = s.exportedAt,
                isRestoring = false,
                error = null,
                onRestore = { password -> viewModel.restore(password) },
            )
            RestoreWalletUiState.Restoring -> FileLoadedContent(
                walletName = "",
                exportedAt = "",
                isRestoring = true,
                error = null,
                onRestore = {},
            )
            is RestoreWalletUiState.Error -> {
                // If we have a parsed backup, show the file-loaded view with error.
                // Otherwise show the awaiting-file view with error.
                val hasFile = s.message == "Wrong password" || s.message == "Failed to restore backup"
                if (hasFile) {
                    FileLoadedContent(
                        walletName = "",
                        exportedAt = "",
                        isRestoring = false,
                        error = s.message,
                        onRestore = { password -> viewModel.restore(password) },
                    )
                } else {
                    AwaitingFileContent(
                        onChooseFile = { fileLauncher.launch(arrayOf("*/*")) },
                        error = s.message,
                    )
                }
            }
            RestoreWalletUiState.Success -> {
                // Handled by LaunchedEffect above.
            }
        }
    }
}

@Composable
private fun AwaitingFileContent(
    onChooseFile: () -> Unit,
    error: String? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(modifier = Modifier.height(48.dp))

        Text(
            text = "Select your .gaelium-wallet backup file to restore.",
            color = GaeliumWhite,
            fontSize = 15.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(bottom = 32.dp),
        )

        OutlinedButton(
            onClick = onChooseFile,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(
                "Choose file",
                color = GaeliumAccent,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }

        if (error != null) {
            Text(
                text = error,
                color = GaeliumAccent,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }
}

@Composable
private fun FileLoadedContent(
    walletName: String,
    exportedAt: String,
    isRestoring: Boolean,
    error: String?,
    onRestore: (CharArray) -> Unit,
) {
    var password by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (walletName.isNotEmpty()) {
            Text(
                text = "Wallet: $walletName",
                color = GaeliumWhite,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            Text(
                text = "Exported: $exportedAt",
                color = GaeliumGrey,
                fontSize = 13.sp,
                modifier = Modifier.padding(bottom = 24.dp),
            )
        }

        Text(
            text = "Enter the password used when this backup was created.",
            color = GaeliumGrey,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(bottom = 16.dp),
        )

        PasswordTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            enabled = !isRestoring,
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

        if (error != null) {
            Text(
                text = error,
                color = GaeliumAccent,
                fontSize = 13.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
            )
        }

        if (isRestoring) {
            CircularProgressIndicator(
                color = GaeliumAccent,
                modifier = Modifier.padding(vertical = 16.dp),
            )
        } else {
            Button(
                onClick = {
                    val chars = password.toCharArray()
                    password = ""
                    onRestore(chars)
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
                    "Restore",
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
    }
}
