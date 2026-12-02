package io.gaelium.wallet.ui.accounts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.gaelium.wallet.ui.common.PasswordTextField
import io.gaelium.wallet.ui.common.SecureScreen
import io.gaelium.wallet.ui.theme.GaeliumAccent
import io.gaelium.wallet.ui.theme.GaeliumBlack
import io.gaelium.wallet.ui.theme.GaeliumGrey
import io.gaelium.wallet.ui.theme.GaeliumWhite
import io.gaelium.wallet.wallet.Wallet

/**
 * Settings > Accounts: the accounts of the open wallet, Rename,
 * Delete (not for the last account) and "Add account". Nothing on this
 * screen can replace the wallet: its only ways out are back, the
 * add-account screen and the private key of one account.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(
    onBack: () -> Unit,
    onAddAccount: (AddAccountMode) -> Unit,
    onShowAccountKey: (Int) -> Unit,
    viewModel: AccountsViewModel = viewModel(factory = AccountsViewModel.Factory),
) {
    SecureScreen()
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val rename by viewModel.rename.collectAsStateWithLifecycle()
    var choosingAdd by remember { mutableStateOf(false) }

    RenameDialog(rename, viewModel)
    DeleteDialogs(viewModel, onShowAccountKey)

    if (choosingAdd) {
        AlertDialog(
            onDismissRequest = { choosingAdd = false },
            title = { Text("Add account", color = GaeliumWhite) },
            text = {
                Text(
                    "The new account is added to this wallet and uses the same password.",
                    color = GaeliumWhite,
                )
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = {
                        choosingAdd = false
                        onAddAccount(AddAccountMode.CREATE)
                    }) { Text("Create new account", color = GaeliumAccent) }
                    TextButton(onClick = {
                        choosingAdd = false
                        onAddAccount(AddAccountMode.IMPORT)
                    }) { Text("Import private key", color = GaeliumAccent) }
                    TextButton(onClick = { choosingAdd = false }) { Text("Cancel", color = GaeliumGrey) }
                }
            },
            containerColor = GaeliumBlack,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GaeliumBlack)
            .navigationBarsPadding(),
    ) {
        TopAppBar(
            title = { Text("Accounts", color = GaeliumWhite) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = GaeliumWhite)
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = GaeliumBlack),
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            accounts.forEach { account ->
                AccountRow(
                    account = account,
                    canDelete = accounts.size >= 2,
                    onRename = { viewModel.startRename(account.index) },
                    onDelete = { viewModel.requestDelete(account.index) },
                )
                HorizontalDivider(color = GaeliumGrey.copy(alpha = 0.3f))
            }
        }

        if (accounts.size < Wallet.MAX_KEYS) {
            Button(
                onClick = { choosingAdd = true },
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = GaeliumAccent, contentColor = GaeliumBlack),
            ) {
                Text("Add account", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 8.dp))
            }
        } else {
            Text(
                text = AddAccountViewModel.LIMIT_MESSAGE,
                color = GaeliumGrey,
                fontSize = 13.sp,
                modifier = Modifier.padding(20.dp),
            )
        }
    }
}

@Composable
private fun AccountRow(
    account: AccountItem,
    canDelete: Boolean,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = account.name,
                color = GaeliumWhite,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = account.shortAddress,
                color = GaeliumGrey,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
            )
            if (account.isActive) {
                Text(text = "Active", color = GaeliumAccent, fontSize = 11.sp)
            }
        }
        TextButton(onClick = onRename) { Text("Rename", color = GaeliumAccent) }
        // The last account cannot be deleted: the option does not appear.
        if (canDelete) {
            TextButton(onClick = onDelete) { Text("Delete", color = GaeliumAccent) }
        }
    }
}

@Composable
private fun RenameDialog(rename: RenameFlow, viewModel: AccountsViewModel) {
    val index = when (rename) {
        RenameFlow.None -> return
        is RenameFlow.Editing -> rename.index
        is RenameFlow.Working -> rename.index
    }
    val working = rename is RenameFlow.Working
    var name by remember(index) { mutableStateOf((rename as? RenameFlow.Editing)?.currentName ?: "") }
    var password by remember(index) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { viewModel.cancelRename() },
        title = { Text("Rename account", color = GaeliumWhite) },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Account name") },
                    singleLine = true,
                    enabled = !working,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    colors = dialogFieldColors(),
                )
                PasswordTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Wallet password") },
                    enabled = !working,
                    modifier = Modifier.fillMaxWidth(),
                    colors = dialogFieldColors(),
                )
                (rename as? RenameFlow.Editing)?.error?.let { Text(it, color = GaeliumAccent, fontSize = 13.sp) }
                if (working) CircularProgressIndicator(color = GaeliumAccent, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(
                enabled = !working && password.isNotEmpty() && name.isNotBlank(),
                onClick = {
                    val chars = password.toCharArray()
                    password = ""
                    viewModel.confirmRename(name, chars)
                },
            ) { Text("Rename", color = GaeliumAccent) }
        },
        dismissButton = {
            TextButton(enabled = !working, onClick = { viewModel.cancelRename() }) { Text("Cancel", color = GaeliumGrey) }
        },
        containerColor = GaeliumBlack,
    )
}

@Composable
private fun DeleteDialogs(viewModel: AccountsViewModel, onShowAccountKey: (Int) -> Unit) {
    val flow by viewModel.delete.collectAsStateWithLifecycle()
    when (val f = flow) {
        DeleteFlow.None -> Unit
        is DeleteFlow.Warning -> AlertDialog(
            onDismissRequest = { viewModel.cancelDelete() },
            title = { Text("Delete account?", color = GaeliumWhite) },
            text = {
                Column {
                    deleteWarningLines(f).forEachIndexed { i, line ->
                        Text(
                            text = line,
                            color = GaeliumWhite,
                            fontWeight = if (i < 2 || (f.reinforced && i == 3)) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    if (!f.balanceKnown) CircularProgressIndicator(color = GaeliumAccent)
                }
            },
            confirmButton = {
                if (f.reinforced) {
                    Column(horizontalAlignment = Alignment.End) {
                        Button(
                            onClick = { onShowAccountKey(f.index) },
                            colors = ButtonDefaults.buttonColors(containerColor = GaeliumAccent, contentColor = GaeliumBlack),
                        ) { Text("Show private key", fontWeight = FontWeight.SemiBold) }
                        TextButton(onClick = { viewModel.continueToPassword() }) {
                            Text("Delete anyway", color = GaeliumAccent)
                        }
                    }
                } else {
                    TextButton(enabled = f.balanceKnown, onClick = { viewModel.continueToPassword() }) {
                        Text("Continue", color = GaeliumAccent)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.cancelDelete() }) { Text("Cancel", color = GaeliumGrey) }
            },
            containerColor = GaeliumBlack,
        )
        is DeleteFlow.Password, is DeleteFlow.Working -> {
            val working = f is DeleteFlow.Working
            val name = (f as? DeleteFlow.Password)?.name ?: (f as DeleteFlow.Working).name
            var password by remember(name) { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { viewModel.cancelDelete() },
                title = { Text("Delete account", color = GaeliumWhite) },
                text = {
                    Column {
                        Text(
                            "Enter the wallet password to delete $name from this phone.",
                            color = GaeliumWhite,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                        PasswordTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("Wallet password") },
                            enabled = !working,
                            modifier = Modifier.fillMaxWidth(),
                            colors = dialogFieldColors(),
                        )
                        (f as? DeleteFlow.Password)?.error?.let { Text(it, color = GaeliumAccent, fontSize = 13.sp) }
                        if (working) CircularProgressIndicator(color = GaeliumAccent, modifier = Modifier.padding(top = 8.dp))
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = !working && password.isNotEmpty(),
                        onClick = {
                            val chars = password.toCharArray()
                            password = ""
                            viewModel.confirmDelete(chars)
                        },
                    ) { Text("Delete", color = GaeliumAccent) }
                },
                dismissButton = {
                    TextButton(enabled = !working, onClick = { viewModel.cancelDelete() }) {
                        Text("Cancel", color = GaeliumGrey)
                    }
                },
                containerColor = GaeliumBlack,
            )
        }
    }
}

@Composable
internal fun dialogFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = GaeliumWhite,
    unfocusedTextColor = GaeliumWhite,
    focusedBorderColor = GaeliumAccent,
    unfocusedBorderColor = GaeliumGrey,
    focusedLabelColor = GaeliumAccent,
    unfocusedLabelColor = GaeliumGrey,
    cursorColor = GaeliumAccent,
)
