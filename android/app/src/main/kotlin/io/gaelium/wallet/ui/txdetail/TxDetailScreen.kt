package io.gaelium.wallet.ui.txdetail

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.gaelium.wallet.tx.TxDetail
import io.gaelium.wallet.tx.TxDirection
import io.gaelium.wallet.ui.theme.GaeliumAccent
import io.gaelium.wallet.util.GaelFormatter
import io.gaelium.wallet.ui.theme.GaeliumBlack
import io.gaelium.wallet.ui.theme.GaeliumCardBg
import io.gaelium.wallet.ui.theme.GaeliumGrey
import io.gaelium.wallet.ui.theme.GaeliumRed
import io.gaelium.wallet.ui.theme.GaeliumWhite
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TxDetailScreen(
    viewModel: TxDetailViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Transaction detail", color = GaeliumWhite) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = GaeliumWhite,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = GaeliumBlack),
            )
        },
        containerColor = GaeliumBlack,
    ) { padding ->
        when (val s = state) {
            TxDetailUiState.Loading -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = GaeliumAccent)
                }
            }

            is TxDetailUiState.Error -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(s.message, color = GaeliumGrey, fontSize = 14.sp)
                }
            }

            is TxDetailUiState.Loaded -> {
                DetailContent(
                    detail = s.detail,
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }
}

@Composable
private fun DetailContent(detail: TxDetail, modifier: Modifier = Modifier) {
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current

    val typeLabel = when (detail.direction) {
        TxDirection.Received -> "Received"
        TxDirection.Sent -> "Sent"
        TxDirection.SelfTransfer -> "Self-transfer"
    }

    val amountColor = when (detail.direction) {
        TxDirection.Received -> GaeliumAccent
        TxDirection.Sent -> GaeliumRed
        TxDirection.SelfTransfer -> GaeliumGrey
    }

    val formattedAmount = GaelFormatter.formatGaelFull(kotlin.math.abs(detail.netAmountSats))
    val sign = when (detail.direction) {
        TxDirection.Received -> "+"
        TxDirection.Sent -> "-"
        TxDirection.SelfTransfer -> ""
    }

    val statusText = when {
        detail.confirmations == 0 -> "Pending"
        else -> "Confirmed at block ${detail.blockHeight ?: "?"}"
    }

    val dateTime = Instant.ofEpochSecond(detail.timestamp)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .background(GaeliumBlack)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Type + Amount
        DetailField("Type", typeLabel)
        DetailField(
            label = "Amount",
            value = "$sign$formattedAmount GAEL",
            valueColor = amountColor,
        )

        // Fee
        if (detail.feeSats >= 0) {
            DetailField("Network fee", "${GaelFormatter.formatGaelFull(detail.feeSats)} GAEL")
        } else {
            DetailField("Network fee", "Unknown")
        }

        // Status + Date
        DetailField("Status", statusText)
        DetailField("Date", dateTime)

        // TXID — tap to copy
        CopyableField(
            label = "TXID",
            value = detail.txid,
            onCopy = {
                clipboardManager.setText(AnnotatedString(detail.txid))
                Toast.makeText(context, "TXID copied", Toast.LENGTH_SHORT).show()
            },
        )

        // Counterparty — tap to copy
        CopyableField(
            label = if (detail.direction == TxDirection.Sent) "Destination" else "From",
            value = detail.counterpartyAddress,
            onCopy = {
                clipboardManager.setText(AnnotatedString(detail.counterpartyAddress))
                Toast.makeText(context, "Address copied", Toast.LENGTH_SHORT).show()
            },
        )

        // Inputs / Outputs count
        DetailField("Inputs", "${detail.inputsCount}")
        DetailField("Outputs", "${detail.outputsCount}")

        // Explorer button
        Button(
            onClick = {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://explorer.gaelium.io/tx/${detail.txid}"))
                context.startActivity(intent)
            },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = GaeliumAccent,
                contentColor = GaeliumBlack,
            ),
        ) {
            Text(
                "View on explorer",
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun DetailField(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color = GaeliumWhite,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(GaeliumCardBg, RoundedCornerShape(8.dp))
            .padding(12.dp),
    ) {
        Text(text = label, color = GaeliumGrey, fontSize = 11.sp)
        Text(
            text = value,
            color = valueColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun CopyableField(label: String, value: String, onCopy: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(GaeliumCardBg, RoundedCornerShape(8.dp))
            .clickable(onClick = onCopy)
            .padding(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, color = GaeliumGrey, fontSize = 11.sp)
            Text(
                text = value,
                color = GaeliumWhite,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Icon(
            Icons.Filled.ContentCopy,
            contentDescription = "Copy",
            tint = GaeliumGrey,
            modifier = Modifier.padding(start = 8.dp, top = 2.dp),
        )
    }
}
