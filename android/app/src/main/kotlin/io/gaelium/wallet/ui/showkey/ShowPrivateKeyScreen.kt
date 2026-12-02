package io.gaelium.wallet.ui.showkey

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.gaelium.wallet.ui.common.PasswordTextField
import io.gaelium.wallet.ui.common.SecureScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.gaelium.wallet.ui.theme.GaeliumAccent
import io.gaelium.wallet.ui.theme.GaeliumBlack
import io.gaelium.wallet.ui.theme.GaeliumGrey
import io.gaelium.wallet.ui.theme.GaeliumWhite

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShowPrivateKeyScreen(
    onBack: () -> Unit,
    viewModel: ShowPrivateKeyViewModel = viewModel(factory = ShowPrivateKeyViewModel.Factory),
) {
    SecureScreen()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val accountLabel by viewModel.accountLabel.collectAsStateWithLifecycle()
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GaeliumBlack),
    ) {
        TopAppBar(
            title = { Text("Show private key", color = GaeliumWhite) },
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

        // From two accounts on: whose key this is.
        accountLabel?.let { name ->
            Text(
                text = name,
                color = GaeliumAccent,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
            )
        }

        when (val s = state) {
            ShowPrivateKeyUiState.AuthRequired,
            ShowPrivateKeyUiState.Verifying,
            is ShowPrivateKeyUiState.AuthError,
            -> AuthContent(
                state = s,
                onReveal = { password -> viewModel.verifyAndReveal(password) },
            )
            is ShowPrivateKeyUiState.Revealed -> RevealedContent(
                state = s,
                onDone = onBack,
                context = context,
            )
        }
    }
}

@Composable
private fun AuthContent(
    state: ShowPrivateKeyUiState,
    onReveal: (CharArray) -> Unit,
) {
    val isVerifying = state is ShowPrivateKeyUiState.Verifying
    var password by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Filled.Warning,
            contentDescription = null,
            tint = GaeliumAccent,
            modifier = Modifier.size(48.dp),
        )

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "Anyone with your private key can steal your funds. " +
                "Never share it, never send it via email or messaging apps, " +
                "never enter it into any website.",
            color = GaeliumWhite,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(bottom = 32.dp),
        )

        PasswordTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            enabled = !isVerifying,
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

        val error = state as? ShowPrivateKeyUiState.AuthError
        if (error != null) {
            Text(
                text = error.message,
                color = GaeliumAccent,
                fontSize = 13.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
            )
        }

        if (isVerifying) {
            CircularProgressIndicator(
                color = GaeliumAccent,
                modifier = Modifier.padding(vertical = 16.dp),
            )
        } else {
            Button(
                onClick = {
                    val chars = password.toCharArray()
                    password = ""
                    onReveal(chars)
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
                    "Reveal private key",
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun RevealedContent(
    state: ShowPrivateKeyUiState.Revealed,
    onDone: () -> Unit,
    context: Context,
) {
    val scope = rememberCoroutineScope()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = GaeliumGrey.copy(alpha = 0.15f),
            ),
            shape = RoundedCornerShape(12.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Private key (WIF)",
                    color = GaeliumGrey,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                Text(
                    text = state.wif,
                    color = GaeliumWhite,
                    fontSize = 14.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = GaeliumGrey.copy(alpha = 0.15f),
            ),
            shape = RoundedCornerShape(12.dp),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "QR code",
                    color = GaeliumGrey,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .align(Alignment.Start)
                        .padding(bottom = 8.dp),
                )
                state.qrBitmap?.let { bitmap ->
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "QR code of private key",
                        modifier = Modifier
                            .fillMaxWidth(0.65f)
                            .aspectRatio(1f),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = ClipData.newPlainText("", state.wif)
                    clipboard.setPrimaryClip(clip)
                    Toast.makeText(context, "Copied (auto-purge 30s)", Toast.LENGTH_SHORT).show()
                    val wifSnapshot = state.wif
                    scope.launch {
                        delay(30_000L)
                        val current = clipboard.primaryClip
                        if (current != null && current.itemCount > 0) {
                            val text = current.getItemAt(0).coerceToText(context).toString()
                            if (text == wifSnapshot) {
                                clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
                            }
                        }
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(
                    "Copy",
                    color = GaeliumAccent,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }

            Button(
                onClick = onDone,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 8.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GaeliumAccent,
                    contentColor = GaeliumBlack,
                ),
            ) {
                Text(
                    "Done",
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "Store this key offline. Do not screenshot.",
            color = GaeliumGrey,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
        )
    }
}
