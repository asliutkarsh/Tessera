package dev.tessera.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.tessera.core.share.Community
import dev.tessera.core.share.ShareLink
import dev.tessera.core.share.SharedWidget
import dev.tessera.core.share.Unreadable
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Says what others will get, and then how it can reach them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSheet(json: String, canPublish: Boolean, onDone: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDone, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ShareChoices(json, canPublish, onDone)
    }
}

@Composable
internal fun ShareChoices(json: String, canPublish: Boolean, onDone: () -> Unit) {
    val opened = remember(json) { SharedWidget.open(json) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Share this widget", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        val widget = opened as? SharedWidget
        val problem = when {
            opened == Unreadable.TELLS_TOO_MUCH -> "A tap on this widget passes on something from the phone it is on to a web page, so it cannot be shared. Describe a change first, such as “Tapping it opens nothing”."
            widget == null -> "This widget cannot be shared, because there is a mistake in it."
            widget.secrets.isNotEmpty() -> "The address at ${words(widget.secrets)} seems to have a key or a name in it. Everybody who gets the widget could use that, so it cannot be shared."
            else -> null
        }
        if (problem != null || widget == null) return@Column NoticeText(Notice(problem.orEmpty(), isError = true))
        Text("Others get the design, with every word that is drawn in it. What you filled in or counted stays with you.")
        widget.reads?.let { Text("They can also see what it reads: $it.") }
        Ways(widget, canPublish, onDone)
    }
}

@Composable
private fun Ways(widget: SharedWidget, canPublish: Boolean, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val link = remember(widget) { ShareLink.address(ShareLink.pack(widget.json)) }
    val name = widget.motion.name
    val picker = rememberLauncherForActivityResult(CreateDocument(JSON)) { to ->
        if (to != null) scope.launch {
            val isSaved = withContext(Dispatchers.IO) {
                try {
                    (context.contentResolver.openOutputStream(to, "wt") ?: throw FileNotFoundException()).use { it.write(widget.json.toByteArray()) }
                    true
                } catch (_: IOException) {
                    false
                }
            }
            Toast.makeText(context, if (isSaved) "Saved" else "It could not be saved there. Pick another place.", Toast.LENGTH_LONG).show()
            if (isSaved) onDone()
        }
    }
    Column {
        val isLong = link.length > MAX_LINK
        PageRow(if (isLong) "Send it" else "Send a link", if (isLong) "This one is too large for a link, so it goes as a file" else "In any app. It opens in Tessera, or in a browser") {
            scope.launch {
                context.send(name, if (isLong) null else link, widget)
                onDone()
            }
        }
        PageRow("Save as a file", "To keep it, or to send it yourself") {
            try {
                picker.launch(widget.fileName)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, "There is no app for files on this phone", Toast.LENGTH_LONG).show()
            }
        }
        if (canPublish) PageRow("Publish to the community", "On GitHub, where you need an account. Everybody can see it with your name there, once somebody has looked at it") {
            val form = Community.publish(name, link)
            if (!form.hasLink) {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Link to $name", link))
                Toast.makeText(context, "The link is copied. Paste it into the form.", Toast.LENGTH_LONG).show()
            }
            context.openPage(form.address)
            onDone()
        }
    }
}

/** With no [link], the drawing goes along as a file. */
private suspend fun Context.send(name: String, link: String?, widget: SharedWidget) {
    val message = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_SUBJECT, name)
    if (link != null) message.setType("text/plain").putExtra(Intent.EXTRA_TEXT, "$name\n$link")
    else {
        val file = withContext(Dispatchers.IO) {
            val folder = File(cacheDir, "shared")
            folder.deleteRecursively()
            folder.mkdirs()
            File(folder, widget.fileName).apply { writeText(widget.json) }
        }
        val address = FileProvider.getUriForFile(this, "$packageName.files", file)
        message.setType(JSON).putExtra(Intent.EXTRA_STREAM, address).putExtra(Intent.EXTRA_TEXT, "$name, a widget for Tessera")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).clipData = ClipData.newRawUri(null, address)
    }
    startActivity(Intent.createChooser(message, null))
}

/** What a widget gets from the internet, in words. Null if that is nothing. */
val SharedWidget.reads: String?
    get() = words(
        listOfNotNull(
            if (places.isEmpty()) null else "the weather in ${words(places)} from Open-Meteo",
            if (hosts.isEmpty()) null else "data from ${words(hosts)}",
        ),
    ).ifEmpty { null }

/** `a, b and c`. */
fun words(list: List<String>): String = if (list.size < 2) list.joinToString("") else "${list.dropLast(1).joinToString()} and ${list.last()}"

private const val JSON = "application/json"

/** Some apps cut longer ones off. */
private const val MAX_LINK = 8_000
