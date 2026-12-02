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
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
    onAccounts: () -> Unit = {},
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val hasPreviousWallet by viewModel.hasPreviousWallet.collectAsStateWithLifecycle()
    val restorePreviousError by viewModel.restorePreviousError.collectAsStateWithLifecycle()
    var confirmRestorePrevious by remember { mutableStateOf(false) }

    if (confirmRestorePrevious) {
        AlertDialog(
            onDismissRequest = { confirmRestorePrevious = false },
            title = { Text("Restore previous wallet?", color = GaeliumWhite) },
            text = {
                Text(
                    "The previous wallet becomes the current one. The current wallet is kept " +
                        "as the backup copy, so nothing is lost. The app will lock. Unlock it " +
                        "with the password of the restored wallet.",
                    color = GaeliumWhite,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestorePrevious = false
                    viewModel.restorePreviousWallet(onRestored = onLockAndNavigate)
                }) { Text("Restore", color = GaeliumAccent) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRestorePrevious = false }) {
                    Text("Cancel", color = GaeliumGrey)
                }
            },
            containerColor = GaeliumBlack,
        )
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) {
            viewModel.cancelExport()
        } else {
            val resolver = context.contentResolver
            viewModel.writeBackup(object : io.gaelium.wallet.backup.BackupDestination {
                // "wt": truncate. With "w" a provider may keep the end of an older, longer file.
                override fun openForWrite() = resolver.openOutputStream(uri, "wt")
                override fun openForRead() = resolver.openInputStream(uri)
            })
        }
    }
    val exportFlow by viewModel.exportFlow.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(exportFlow) {
        val pick = exportFlow as? ExportFlow.PickFile ?: return@LaunchedEffect
        viewModel.filePickerShown()
        exportLauncher.launch(pick.filename)
    }
    if (exportFlow is ExportFlow.AskPassword || exportFlow == ExportFlow.Checking) {
        ExportPasswordDialog(
            flow = exportFlow,
            onConfirm = { viewModel.confirmExportPassword(it) },
            onCancel = { viewModel.cancelExport() },
        )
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
            icon = Icons.Filled.Person,
            label = "Accounts",
            onClick = onAccounts,
        )
        HorizontalDivider(color = GaeliumGrey.copy(alpha = 0.3f))

        BiometricSettingsRow()

        PaymentNotificationsRow()

        SettingsRow(
            icon = Icons.Filled.Download,
            label = "Export encrypted backup",
            onClick = { viewModel.startExport() },
        )
        HorizontalDivider(color = GaeliumGrey.copy(alpha = 0.3f))

        SettingsRow(
            icon = Icons.Filled.Key,
            label = "Show private key",
            onClick = onShowPrivateKey,
        )
        HorizontalDivider(color = GaeliumGrey.copy(alpha = 0.3f))

        if (hasPreviousWallet) {
            SettingsRow(
                icon = Icons.Filled.Restore,
                label = "Restore previous wallet",
                onClick = { confirmRestorePrevious = true },
            )
            HorizontalDivider(color = GaeliumGrey.copy(alpha = 0.3f))
        }
        restorePreviousError?.let { message ->
            Text(
                text = message,
                color = GaeliumAccent,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }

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
            SettingsUiState.ExportNotVerified -> {
                Text(
                    text = SettingsViewModel.EXPORT_NOT_VERIFIED_MESSAGE,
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

/** The wallet password before an export: the backup is decrypted with it first. */
@Composable
private fun ExportPasswordDialog(
    flow: ExportFlow,
    onConfirm: (CharArray) -> Unit,
    onCancel: () -> Unit,
) {
    val working = flow == ExportFlow.Checking
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Export encrypted backup", color = GaeliumWhite) },
        text = {
            Column {
                Text(
                    SettingsViewModel.EXPORT_PASSWORD_TEXT,
                    color = GaeliumWhite,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                io.gaelium.wallet.ui.common.PasswordTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Wallet password") },
                    enabled = !working,
                    modifier = Modifier.fillMaxWidth(),
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedTextColor = GaeliumWhite,
                        unfocusedTextColor = GaeliumWhite,
                        focusedBorderColor = GaeliumAccent,
                        unfocusedBorderColor = GaeliumGrey,
                        focusedLabelColor = GaeliumAccent,
                        unfocusedLabelColor = GaeliumGrey,
                        cursorColor = GaeliumAccent,
                    ),
                )
                (flow as? ExportFlow.AskPassword)?.error?.let {
                    Text(it, color = GaeliumAccent, fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !working && password.isNotEmpty(),
                onClick = {
                    val chars = password.toCharArray()
                    password = ""
                    onConfirm(chars)
                },
            ) { Text("Continue", color = GaeliumAccent) }
        },
        dismissButton = {
            TextButton(enabled = !working, onClick = onCancel) {
                Text("Cancel", color = GaeliumGrey)
            }
        },
        containerColor = GaeliumBlack,
    )
}

/**
 * "Unlock with biometrics": only when a strong biometric is set up on
 * the phone. On needs the wallet password; off needs nothing.
 */
@Composable
private fun BiometricSettingsRow(
    viewModel: BiometricSettingsViewModel = viewModel(factory = BiometricSettingsViewModel.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val flow by viewModel.flow.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val activity = LocalContext.current as? androidx.fragment.app.FragmentActivity
    val authenticator = remember(activity) {
        activity?.let { io.gaelium.wallet.security.biometric.AndroidBiometricAuthenticator(it) }
    }
    // Back from the phone settings (a fingerprint added): read the state again.
    androidx.lifecycle.compose.LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    if (authenticator == null) return
    // Hidden without compatible hardware or before Android 10; greyed,
    // with a hint, when the hardware is there but nothing is enrolled.
    val row = biometricRow(state)
    if (row == BiometricRow.HIDDEN) return
    val greyed = row == BiometricRow.GREYED

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .alpha(if (greyed) 0.5f else 1f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Fingerprint,
            contentDescription = null,
            tint = GaeliumAccent,
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f).padding(start = 16.dp)) {
            Text(
                text = BiometricSettingsViewModel.TITLE,
                color = GaeliumWhite,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = if (state.enabled) BiometricSettingsViewModel.ON else BiometricSettingsViewModel.OFF,
                color = GaeliumAccent,
                fontSize = 12.sp,
            )
            Text(
                text = if (greyed) BiometricSettingsViewModel.ENROLL_HINT else BiometricSettingsViewModel.EXPLANATION,
                color = GaeliumGrey,
                fontSize = 12.sp,
            )
            (state.notice ?: message)?.let { Text(text = it, color = GaeliumAccent, fontSize = 12.sp) }
        }
        androidx.compose.material3.Switch(
            checked = state.enabled,
            enabled = !greyed && flow == BiometricEnableFlow.None,
            onCheckedChange = { on -> if (on) viewModel.startEnable() else viewModel.disable() },
        )
    }
    HorizontalDivider(color = GaeliumGrey.copy(alpha = 0.3f))

    if (flow != BiometricEnableFlow.None) {
        val working = flow == BiometricEnableFlow.Working
        var password by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { viewModel.cancelEnable() },
            title = { Text(BiometricSettingsViewModel.TITLE, color = GaeliumWhite) },
            text = {
                Column {
                    Text(
                        "Enter the wallet password to turn on biometric unlock.",
                        color = GaeliumWhite,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    io.gaelium.wallet.ui.common.PasswordTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Wallet password") },
                        enabled = !working,
                        modifier = Modifier.fillMaxWidth(),
                        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                            focusedTextColor = GaeliumWhite,
                            unfocusedTextColor = GaeliumWhite,
                            focusedBorderColor = GaeliumAccent,
                            unfocusedBorderColor = GaeliumGrey,
                            focusedLabelColor = GaeliumAccent,
                            unfocusedLabelColor = GaeliumGrey,
                            cursorColor = GaeliumAccent,
                        ),
                    )
                    (flow as? BiometricEnableFlow.AskPassword)?.error?.let {
                        Text(it, color = GaeliumAccent, fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !working && password.isNotEmpty(),
                    onClick = {
                        val chars = password.toCharArray()
                        password = ""
                        viewModel.confirmEnable(chars, authenticator)
                    },
                ) { Text("Continue", color = GaeliumAccent) }
            },
            dismissButton = {
                TextButton(enabled = !working, onClick = { viewModel.cancelEnable() }) {
                    Text("Cancel", color = GaeliumGrey)
                }
            },
            containerColor = GaeliumBlack,
        )
    }
}

/**
 * "Payment notifications", off by default. Turning it on asks for the
 * notification permission on Android 13+; refused, the option stays off.
 */
@Composable
private fun PaymentNotificationsRow(
    viewModel: PaymentNotificationsViewModel = viewModel(factory = PaymentNotificationsViewModel.Factory),
) {
    val enabled by viewModel.enabled.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.enable() else viewModel.permissionDenied()
    }
    androidx.compose.runtime.LaunchedEffect(enabled) {
        if (enabled && !io.gaelium.wallet.notify.AndroidPaymentNotifier.canPost(context)) {
            viewModel.notificationsBlocked()
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Notifications,
            contentDescription = null,
            tint = GaeliumAccent,
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f).padding(start = 16.dp)) {
            Text(
                text = PaymentNotificationsViewModel.TITLE,
                color = GaeliumWhite,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = if (enabled) PaymentNotificationsViewModel.ON else PaymentNotificationsViewModel.OFF,
                color = GaeliumAccent,
                fontSize = 12.sp,
            )
            Text(text = PaymentNotificationsViewModel.EXPLANATION, color = GaeliumGrey, fontSize = 12.sp)
            message?.let { Text(text = it, color = GaeliumAccent, fontSize = 12.sp) }
        }
        androidx.compose.material3.Switch(
            checked = enabled,
            onCheckedChange = { on ->
                when {
                    !on -> viewModel.disable()
                    android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                        androidx.core.content.ContextCompat.checkSelfPermission(
                            context,
                            android.Manifest.permission.POST_NOTIFICATIONS,
                        ) != android.content.pm.PackageManager.PERMISSION_GRANTED ->
                        permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    else -> viewModel.enable()
                }
            },
        )
    }
    HorizontalDivider(color = GaeliumGrey.copy(alpha = 0.3f))

    // A permanent way back to the autostart page, under the option,
    // when it is on and a known page resolves on this phone.
    val knownAutostartPage = remember(context) { AutostartSettings.hasKnownPage(context) }
    if (autostartLineVisible(enabled, knownAutostartPage)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 58.dp, end = 20.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = PaymentNotificationsViewModel.AUTOSTART_LINE,
                color = GaeliumGrey,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { AutostartSettings.openFrom(context) }) {
                Text(PaymentNotificationsViewModel.AUTOSTART_OPEN_SETTINGS, color = GaeliumAccent)
            }
        }
        HorizontalDivider(color = GaeliumGrey.copy(alpha = 0.3f))
    }

    // Once, the first time the option is turned on.
    val showNote by viewModel.showNote.collectAsStateWithLifecycle()
    if (showNote) {
        AlertDialog(
            onDismissRequest = { viewModel.noteDismissed() },
            title = { Text(PaymentNotificationsViewModel.NOTE_TITLE, color = GaeliumWhite) },
            text = { Text(PaymentNotificationsViewModel.NOTE_TEXT, color = GaeliumWhite) },
            confirmButton = {
                TextButton(onClick = { viewModel.noteDismissed() }) {
                    Text(PaymentNotificationsViewModel.NOTE_OK, color = GaeliumAccent)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewModel.noteDismissed()
                    AutostartSettings.openFrom(context)
                }) {
                    Text(PaymentNotificationsViewModel.NOTE_OPEN_SETTINGS, color = GaeliumAccent)
                }
            },
            containerColor = GaeliumBlack,
        )
    }
}
