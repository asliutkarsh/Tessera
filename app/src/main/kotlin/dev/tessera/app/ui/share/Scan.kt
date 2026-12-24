package dev.tessera.app.ui.share

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

/** Reads one QR code with the camera. Null on a phone without one. */
@Composable
fun rememberQrScanner(onResult: (String) -> Unit, onRefused: () -> Unit): (() -> Unit)? {
    val scan = rememberLauncherForActivityResult(ScanContract()) { result -> result.contents?.let(onResult) }
    // Asked for here, because the scanner itself just closes when it is refused.
    val askForCamera = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        if (granted) scan.launch(OPTIONS) else onRefused()
    }
    if (!LocalContext.current.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) return null
    return { askForCamera.launch(Manifest.permission.CAMERA) }
}

private val OPTIONS = ScanOptions()
    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
    .setPrompt("Point the camera at the QR code of a widget")
    .setBeepEnabled(false)
    // The manifest decides, which is portrait.
    .setOrientationLocked(false)
