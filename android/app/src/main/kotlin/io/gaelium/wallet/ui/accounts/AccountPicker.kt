package io.gaelium.wallet.ui.accounts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.gaelium.wallet.ui.theme.GaeliumAccent
import io.gaelium.wallet.ui.theme.GaeliumBlack
import io.gaelium.wallet.ui.theme.GaeliumGrey
import io.gaelium.wallet.ui.theme.GaeliumWhite
import io.gaelium.wallet.util.GaelFormatter

/** Text for a balance in the accounts lists. */
fun balanceText(balance: AccountBalance?): String = when (balance) {
    null, AccountBalance.Loading -> "Loading balance"
    is AccountBalance.Loaded -> "${GaelFormatter.formatGaelAdaptive(balance.totalSats)} GAEL"
    AccountBalance.Failed -> "Balance unavailable"
}

/** The active account's name on Home, from two accounts on. A tap opens the list. */
@Composable
fun ActiveAccountChip(name: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .padding(top = 4.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = name,
            color = GaeliumAccent,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            imageVector = Icons.Filled.ArrowDropDown,
            contentDescription = "Choose account",
            tint = GaeliumAccent,
        )
    }
}

/** The list of accounts with their balances; choosing one makes it active. */
@Composable
fun AccountPickerDialog(
    accounts: List<AccountItem>,
    balances: Map<String, AccountBalance>,
    onChoose: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Accounts", color = GaeliumWhite) },
        text = {
            Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                accounts.forEachIndexed { position, account ->
                    if (position > 0) HorizontalDivider(color = GaeliumGrey.copy(alpha = 0.3f))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onChoose(account.index) }
                            .padding(vertical = 10.dp),
                    ) {
                        Text(
                            text = account.name,
                            color = if (account.isActive) GaeliumAccent else GaeliumWhite,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = account.shortAddress,
                            color = GaeliumGrey,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                        Text(
                            text = balanceText(balances[account.address]),
                            color = GaeliumWhite,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close", color = GaeliumAccent) }
        },
        containerColor = GaeliumBlack,
    )
}
