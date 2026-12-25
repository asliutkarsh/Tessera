package dev.tessera.app.ui

import android.content.ActivityNotFoundException
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tessera.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Opens Android's own picker, which shows the app nothing but the picture that is picked. */
@Composable
fun rememberPicturePicker(onPick: (Uri) -> Unit): () -> Unit {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { it?.let(onPick) }
    return {
        try {
            picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "There is no app for pictures on this phone", Toast.LENGTH_LONG).show()
        }
    }
}

/** The picture that goes to the AI with the words, and who gets to see it. */
@Composable
fun PictureRow(model: MakerModel, picture: File, modifier: Modifier = Modifier) {
    val ai by model.ai.collectAsStateWithLifecycle()
    val image by produceState<ImageBitmap?>(null, picture) {
        value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(picture.path, BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap() }
    }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(
            image?.let { BitmapPainter(it) } ?: ColorPainter(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentDescription = "Your picture",
            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentScale = ContentScale.Crop,
        )
        Hint("Goes to ${ai?.selected?.shortTitle ?: "the AI you choose"} with your words", Modifier.weight(1f))
        IconButton(onClick = model::removePicture) { Icon(painterResource(R.drawable.ic_close), contentDescription = "Remove the picture") }
    }
}
