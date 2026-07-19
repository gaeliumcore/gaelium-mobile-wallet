package io.gaelium.wallet.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.SyncAlt
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.gaelium.wallet.tx.TxDirection
import io.gaelium.wallet.tx.TxSummary
import io.gaelium.wallet.ui.theme.GaeliumAccent
import io.gaelium.wallet.ui.theme.GaeliumCardBg
import io.gaelium.wallet.ui.theme.GaeliumGrey
import io.gaelium.wallet.ui.theme.GaeliumRed
import io.gaelium.wallet.ui.theme.GaeliumWhite
import io.gaelium.wallet.util.GaelFormatter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun TxCard(tx: TxSummary, onClick: () -> Unit) {
    val (icon, tint, label) = when (tx.direction) {
        TxDirection.Received -> Triple(Icons.Filled.ArrowDownward, GaeliumAccent, "Received")
        TxDirection.Sent -> Triple(Icons.Filled.ArrowUpward, GaeliumRed, "Sent")
        TxDirection.SelfTransfer -> Triple(Icons.Filled.SyncAlt, GaeliumGrey, "Self")
    }

    val formattedAmount = GaelFormatter.formatGaelAdaptive(kotlin.math.abs(tx.netAmountSats))
    val sign = when (tx.direction) {
        TxDirection.Received -> "+"
        TxDirection.Sent -> "-"
        TxDirection.SelfTransfer -> ""
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = GaeliumCardBg),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(24.dp),
            )

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = label,
                        color = GaeliumWhite,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (tx.confirmations == 0) {
                            PendingChip()
                        }
                        Text(
                            text = "$sign$formattedAmount GAEL",
                            color = tint,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = abbreviateAddress(tx.counterpartyAddress),
                        color = GaeliumGrey,
                        fontSize = 11.sp,
                    )
                    Text(
                        text = formatRelativeTime(tx.timestamp),
                        color = GaeliumGrey,
                        fontSize = 11.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun PendingChip() {
    Card(
        shape = RoundedCornerShape(4.dp),
        colors = CardDefaults.cardColors(
            containerColor = GaeliumGrey.copy(alpha = 0.25f),
        ),
    ) {
        Text(
            text = "pending",
            color = GaeliumGrey,
            fontSize = 10.sp,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}

/** Format address as `ABCDE...WXYZ` (5 first + 4 last). */
fun abbreviateAddress(address: String): String {
    if (address.length <= 11) return address
    return "${address.take(5)}…${address.takeLast(4)}"
}

fun formatRelativeTime(epochSeconds: Long): String {
    val now = System.currentTimeMillis() / 1000
    val diff = now - epochSeconds
    return when {
        diff < 60 -> "Just now"
        diff < 3600 -> "${diff / 60} min ago"
        diff < 86400 -> "${diff / 3600}h ago"
        diff < 172800 -> "Yesterday"
        else -> {
            val date = Instant.ofEpochSecond(epochSeconds)
                .atZone(ZoneId.systemDefault()).toLocalDate()
            val today = LocalDate.now()
            if (date.year == today.year) {
                date.format(DateTimeFormatter.ofPattern("MMM d"))
            } else {
                date.format(DateTimeFormatter.ofPattern("MMM yyyy"))
            }
        }
    }
}
