package io.gaelium.wallet.ui.scanqr

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import io.gaelium.wallet.ui.theme.GaeliumAccent
import io.gaelium.wallet.ui.theme.GaeliumBlack

@Composable
fun ScanQrScreen(
    navController: NavController,
    vm: ScanQrViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val activity = context as? Activity
        val permanentlyDenied = !granted && activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(
                activity,
                Manifest.permission.CAMERA,
            )
        vm.onPermissionResult(granted, permanentlyDenied)
    }

    LaunchedEffect(Unit) {
        val already = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        if (already) {
            vm.onPermissionResult(granted = true, permanentlyDenied = false)
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // When scanned, write result and pop back.
    LaunchedEffect(state) {
        if (state is ScanQrUiState.Scanned) {
            val payload = (state as ScanQrUiState.Scanned).payload
            navController.previousBackStackEntry
                ?.savedStateHandle
                ?.set(ScanQrResultKey, payload)
            navController.popBackStack()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(GaeliumBlack),
    ) {
        when (state) {
            ScanQrUiState.Idle -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = GaeliumAccent)
                }
            }

            ScanQrUiState.PermissionRequired -> {
                PermissionMessage(
                    text = "Camera permission is required to scan QR codes.",
                    buttonText = "Grant permission",
                    onButtonClick = {
                        permissionLauncher.launch(Manifest.permission.CAMERA)
                    },
                    onCancel = { navController.popBackStack() },
                )
            }

            ScanQrUiState.PermissionPermanentlyDenied -> {
                PermissionMessage(
                    text = "Camera permission was permanently denied. Please enable it in Settings.",
                    buttonText = "Open Settings",
                    onButtonClick = {
                        val intent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        )
                        context.startActivity(intent)
                    },
                    onCancel = { navController.popBackStack() },
                )
            }

            ScanQrUiState.Scanning -> {
                ScannerView(
                    onScanned = { vm.onScanSuccess(it) },
                    onError = { vm.onScanError(it) },
                )
            }

            is ScanQrUiState.Scanned -> {
                // Handled by LaunchedEffect above; brief loading state.
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = GaeliumAccent)
                }
            }

            is ScanQrUiState.Error -> {
                PermissionMessage(
                    text = "Scan error: ${(state as ScanQrUiState.Error).message}",
                    buttonText = "Retry",
                    onButtonClick = { vm.reset() },
                    onCancel = { navController.popBackStack() },
                )
            }
        }

        // Cancel button always visible at the bottom.
        OutlinedButton(
            onClick = { navController.popBackStack() },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 32.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
        ) {
            Text("Cancel")
        }
    }
}

@Composable
private fun ScannerView(
    onScanned: (String) -> Unit,
    onError: (String) -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var barcodeView: DecoratedBarcodeView? = null

    AndroidView(
        factory = { ctx ->
            DecoratedBarcodeView(ctx).apply {
                decodeContinuous(object : BarcodeCallback {
                    override fun barcodeResult(result: BarcodeResult?) {
                        result?.text?.let { onScanned(it) }
                    }
                })
                barcodeView = this
            }
        },
        modifier = Modifier.fillMaxSize(),
    )

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> barcodeView?.resume()
                Lifecycle.Event.ON_PAUSE -> barcodeView?.pause()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            barcodeView?.pause()
        }
    }
}

@Composable
private fun PermissionMessage(
    text: String,
    buttonText: String,
    onButtonClick: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text = text, color = Color.White)
        Spacer(modifier = Modifier.height(16.dp))
        Button(
            onClick = onButtonClick,
            colors = ButtonDefaults.buttonColors(containerColor = GaeliumAccent),
        ) {
            Text(buttonText)
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
            onClick = onCancel,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
        ) {
            Text("Cancel")
        }
    }
}
