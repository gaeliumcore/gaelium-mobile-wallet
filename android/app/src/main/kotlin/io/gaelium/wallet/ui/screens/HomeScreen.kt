package io.gaelium.wallet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import io.gaelium.wallet.ui.accounts.AccountPickerDialog
import io.gaelium.wallet.ui.accounts.AccountsViewModel
import io.gaelium.wallet.ui.accounts.ActiveAccountChip
import io.gaelium.wallet.ui.common.TxCard
import io.gaelium.wallet.ui.home.HomeUiState
import io.gaelium.wallet.ui.home.HomeViewModel
import io.gaelium.wallet.ui.home.pendingMaturingLine
import io.gaelium.wallet.ui.theme.GaeliumAccent
import io.gaelium.wallet.ui.theme.GaeliumBlack
import io.gaelium.wallet.ui.theme.GaeliumGrey
import io.gaelium.wallet.ui.theme.GaeliumWhite
import io.gaelium.wallet.util.GaelFormatter

@Composable
fun HomeScreen(
    onNavigateToReceive: () -> Unit,
    onNavigateToSend: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToHistory: () -> Unit = {},
    onNavigateToTxDetail: (String) -> Unit = {},
    viewModel: HomeViewModel = viewModel(factory = HomeViewModel.Factory),
    accountsViewModel: AccountsViewModel = viewModel(factory = AccountsViewModel.Factory),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val recentTxs by viewModel.recentTxs.collectAsStateWithLifecycle()
    var showFullBalance by remember { mutableStateOf(false) }

    // Account selector: only from two accounts on.
    val showSelector by accountsViewModel.showSelector.collectAsStateWithLifecycle()
    val accounts by accountsViewModel.accounts.collectAsStateWithLifecycle()
    val balances by accountsViewModel.balances.collectAsStateWithLifecycle()
    var showAccountList by remember { mutableStateOf(false) }
    if (showSelector && showAccountList) {
        AccountPickerDialog(
            accounts = accounts,
            balances = balances,
            onChoose = { index ->
                showAccountList = false
                accountsViewModel.select(index)
            },
            onDismiss = { showAccountList = false },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GaeliumBlack)
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Invisible spacer to balance the settings icon for centering
            IconButton(onClick = {}, enabled = false, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.Filled.Settings,
                    contentDescription = null,
                    tint = GaeliumBlack, // invisible
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "Gaelium Wallet",
                    color = GaeliumWhite,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (showSelector) {
                    accounts.firstOrNull { it.isActive }?.let { active ->
                        ActiveAccountChip(name = active.name, onClick = {
                            accountsViewModel.loadBalances()
                            showAccountList = true
                        })
                    }
                }
            }
            IconButton(onClick = onNavigateToSettings) {
                Icon(
                    imageVector = Icons.Filled.Settings,
                    contentDescription = "Settings",
                    tint = GaeliumGrey,
                )
            }
        }

        // Balance card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "Balance",
                color = GaeliumGrey,
                fontSize = 14.sp,
            )

            when (val s = state) {
                HomeUiState.WalletLocked -> {
                    Text(
                        text = "Wallet not loaded",
                        color = GaeliumGrey,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
                HomeUiState.Loading -> {
                    CircularProgressIndicator(
                        color = GaeliumAccent,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
                is HomeUiState.Success -> {
                    Text(
                        text = "${GaelFormatter.formatGaelAdaptive(s.totalSats)} GAEL",
                        color = GaeliumWhite,
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .clickable { showFullBalance = true },
                    )
                    // Same words and numbers as the Send screen, only if non-zero.
                    s.detailLine?.let { line ->
                        Text(
                            text = line,
                            color = GaeliumGrey,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    Text(
                        text = s.address.take(8) + "\u2026" + s.address.takeLast(6),
                        color = GaeliumGrey,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = 8.dp),
                    )

                    if (showFullBalance) {
                        AlertDialog(
                            onDismissRequest = { showFullBalance = false },
                            title = { Text("Full balance", color = GaeliumWhite) },
                            text = {
                                Column {
                                    Text(
                                        text = "${GaelFormatter.formatGaelFull(s.totalSats)} GAEL",
                                        color = GaeliumWhite,
                                        fontSize = 16.sp,
                                    )
                                    pendingMaturingLine(s.pendingSats, s.maturingSats, GaelFormatter::formatGaelFull)?.let { line ->
                                        Text(
                                            text = line,
                                            color = GaeliumGrey,
                                            fontSize = 14.sp,
                                            modifier = Modifier.padding(top = 4.dp),
                                        )
                                    }
                                }
                            },
                            confirmButton = {
                                TextButton(onClick = { showFullBalance = false }) {
                                    Text("Close", color = GaeliumAccent)
                                }
                            },
                            containerColor = GaeliumBlack,
                        )
                    }
                }
                is HomeUiState.Error -> {
                    Text(
                        text = "Failed to load balance",
                        color = GaeliumWhite,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    Text(
                        text = s.message,
                        color = GaeliumGrey,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    TextButton(
                        onClick = { viewModel.refresh() },
                        modifier = Modifier.padding(top = 8.dp),
                    ) {
                        Text("Retry", color = GaeliumAccent)
                    }
                }
            }
        }

        // Send/Receive buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Button(
                onClick = onNavigateToReceive,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GaeliumAccent,
                    contentColor = GaeliumBlack,
                ),
            ) {
                Text("Receive", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 8.dp))
            }
            Button(
                onClick = onNavigateToSend,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GaeliumAccent,
                    contentColor = GaeliumBlack,
                ),
            ) {
                Text("Send", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 8.dp))
            }
        }

        // Recent transactions section
        if (recentTxs.isNotEmpty()) {
            Text(
                text = "Recent transactions",
                color = GaeliumWhite,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 24.dp, bottom = 8.dp),
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                recentTxs.forEach { tx ->
                    TxCard(tx = tx, onClick = { onNavigateToTxDetail(tx.txid) })
                }
            }

            TextButton(
                onClick = onNavigateToHistory,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            ) {
                Text("See full history", color = GaeliumAccent)
            }
        }
    }
}
