package io.gaelium.wallet.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.gaelium.wallet.ui.theme.GaeliumAccent
import io.gaelium.wallet.ui.theme.GaeliumBlack
import io.gaelium.wallet.ui.theme.GaeliumGrey
import io.gaelium.wallet.ui.theme.GaeliumWhite

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onLockAndNavigate: () -> Unit,
    onShowPrivateKey: () -> Unit,
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            val outputStream = context.contentResolver.openOutputStream(uri)
            if (outputStream != null) {
                viewModel.writeBackup(outputStream)
            } else {
                viewModel.dismissFeedback()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GaeliumBlack)
            .navigationBarsPadding(),
    ) {
        TopAppBar(
            title = { Text("Settings", color = GaeliumWhite) },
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

        SettingsRow(
            icon = Icons.Filled.Download,
            label = "Export encrypted backup",
            onClick = { exportLauncher.launch(viewModel.suggestBackupFilename()) },
        )
        HorizontalDivider(color = GaeliumGrey.copy(alpha = 0.3f))

        SettingsRow(
            icon = Icons.Filled.Key,
            label = "Show private key",
            onClick = onShowPrivateKey,
        )
        HorizontalDivider(color = GaeliumGrey.copy(alpha = 0.3f))

        SettingsRow(
            icon = Icons.Filled.Lock,
            label = "Lock wallet",
            onClick = {
                viewModel.lockWallet()
                onLockAndNavigate()
            },
        )

        // Export feedback
        when (val s = state) {
            SettingsUiState.Idle -> {}
            SettingsUiState.Exporting -> {
                Text(
                    text = "Exporting backup…",
                    color = GaeliumGrey,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
            is SettingsUiState.ExportSuccess -> {
                Text(
                    text = "Backup exported successfully",
                    color = GaeliumAccent,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
            is SettingsUiState.ExportError -> {
                Text(
                    text = "Export failed: ${s.message}",
                    color = GaeliumAccent,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        Text(
            text = "v${io.gaelium.wallet.BuildConfig.VERSION_NAME}",
            color = GaeliumGrey,
            fontSize = 11.sp,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(bottom = 24.dp),
        )
    }
}

@Composable
private fun SettingsRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = GaeliumAccent,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            color = GaeliumWhite,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 16.dp),
        )
    }
}
