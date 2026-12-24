package dev.tessera.app.ui.share

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** Shows an import link as a QR code, or says that the widget is too large for one. */
@Composable
fun QrDialog(link: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val code = remember(link) { qrCode(link) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (code == null) "Too large for a QR code" else "Scan to import") },
        text = { QrContent(code) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = { TextButton(onClick = { context.shareLink(link) }) { Text("Share link") } },
    )
}

@Composable
internal fun QrContent(code: Bitmap?) {
    if (code == null) return Text("A code for this widget would be too dense to scan reliably. Share the link instead.")
    val image = remember(code) { code.asImageBitmap() }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Canvas(
            Modifier.fillMaxWidth().aspectRatio(1f)
                .background(androidx.compose.ui.graphics.Color.White, RoundedCornerShape(12.dp))
                .semantics { contentDescription = "QR code of this widget" },
        ) {
            // Whole pixels per square, so that all of them are the same size.
            val scale = (size.minDimension / code.width).toInt().coerceAtLeast(1)
            val side = code.width * scale
            val start = ((size.minDimension - side) / 2).toInt()
            drawImage(image, dstOffset = IntOffset(start, start), dstSize = IntSize(side, side), filterQuality = FilterQuality.None)
        }
        Text("On the other phone, open Tessera, tap New widget and then Scan a QR code.")
    }
}

private fun Context.shareLink(link: String) {
    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link), null))
}

/** Version 25 at level L. With more than its 117 squares a side, one phone cannot read them off the screen of another. */
private const val MAX_LENGTH = 1273

/** Up to here level M, which survives more glare, needs no more than 73 squares a side. */
private const val MAX_LENGTH_M = 362

/** One pixel per square, black on white, with the four white squares around it that readers need. */
internal fun qrCode(link: String): Bitmap? {
    if (link.length > MAX_LENGTH) return null
    val hints = mapOf(
        EncodeHintType.ERROR_CORRECTION to if (link.length <= MAX_LENGTH_M) ErrorCorrectionLevel.M else ErrorCorrectionLevel.L,
        EncodeHintType.MARGIN to 4,
    )
    val matrix = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 0, 0, hints)
    val pixels = IntArray(matrix.width * matrix.height) { i ->
        if (matrix.get(i % matrix.width, i / matrix.width)) Color.BLACK else Color.WHITE
    }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
}
