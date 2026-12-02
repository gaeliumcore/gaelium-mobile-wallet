package io.gaelium.wallet.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.gaelium.wallet.ui.receive.ReceiveUiState
import io.gaelium.wallet.ui.receive.ReceiveViewModel
import io.gaelium.wallet.ui.theme.GaeliumAccent
import io.gaelium.wallet.ui.theme.GaeliumBlack
import io.gaelium.wallet.ui.theme.GaeliumGrey
import io.gaelium.wallet.ui.theme.GaeliumWhite
import java.io.File
import java.io.FileOutputStream

@Composable
fun ReceiveScreen(
    onBack: () -> Unit,
    viewModel: ReceiveViewModel = viewModel(factory = ReceiveViewModel.Factory),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val accountLabel by viewModel.accountLabel.collectAsStateWithLifecycle()
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GaeliumBlack)
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top,
    ) {
        Text(
            text = "Receive",
            color = GaeliumWhite,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 16.dp, bottom = if (accountLabel == null) 24.dp else 4.dp),
        )
        // From two accounts on: which account receives.
        accountLabel?.let { name ->
            Text(
                text = name,
                color = GaeliumAccent,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = 20.dp),
            )
        }

        when (val s = state) {
            ReceiveUiState.WalletLocked -> {
                Text("Wallet not loaded", color = GaeliumGrey, fontSize = 14.sp)
            }
            ReceiveUiState.Loading -> {
                CircularProgressIndicator(color = GaeliumAccent)
            }
            is ReceiveUiState.Ready -> {
                Text(
                    text = "Scan or copy the address to receive GAEL",
                    color = GaeliumGrey,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(bottom = 24.dp),
                )

                Image(
                    bitmap = s.qrBitmap.asImageBitmap(),
                    contentDescription = "QR code for ${s.address}",
                    modifier = Modifier
                        .fillMaxWidth(0.7f)
                        .aspectRatio(1f)
                        .padding(bottom = 24.dp),
                )

                Text(
                    text = s.address,
                    color = GaeliumWhite,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                )

                Column(modifier = Modifier.fillMaxWidth().padding(top = 24.dp)) {
                    OutlinedButton(
                        onClick = { copyToClipboard(context, s.address) },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            "Copy address",
                            color = GaeliumAccent,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }

                    OutlinedButton(
                        onClick = { shareAddress(context, s.address) },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            "Share address",
                            color = GaeliumAccent,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }

                    OutlinedButton(
                        onClick = { shareQrImage(context, s.qrBitmap) },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            "Share QR as image",
                            color = GaeliumAccent,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                }
            }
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
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText("", text)
    clipboard.setPrimaryClip(clip)
    Toast.makeText(context, "Address copied", Toast.LENGTH_SHORT).show()
}

private fun shareAddress(context: Context, address: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, address)
    }
    context.startActivity(Intent.createChooser(intent, "Share address"))
}

private fun shareQrImage(context: Context, bitmap: Bitmap) {
    val cacheDir = File(context.cacheDir, "shared_qr")
    cacheDir.mkdirs()
    val file = File(cacheDir, "gaelium_address_qr.png")
    FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }

    val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
    )

    val intent = Intent(Intent.ACTION_SEND)
    io.gaelium.wallet.ui.receive.QrShare.fill(
        object : io.gaelium.wallet.ui.receive.ShareIntentWriter<android.net.Uri> {
            override fun setType(mimeType: String) { intent.type = mimeType }
            override fun putStream(uri: android.net.Uri) { intent.putExtra(Intent.EXTRA_STREAM, uri) }
            // ClipData: what the share sheet uses for its preview (was absent).
            override fun setClipData(label: String, uri: android.net.Uri) {
                intent.clipData = ClipData.newUri(context.contentResolver, label, uri)
            }
            override fun grantReadPermission() { intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        },
        uri,
    )
    context.startActivity(Intent.createChooser(intent, io.gaelium.wallet.ui.receive.QrShare.CHOOSER_TITLE))
}
