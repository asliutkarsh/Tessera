package dev.tessera.app.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import dev.tessera.app.R
import dev.tessera.app.data.motionOf
import dev.tessera.app.graph
import dev.tessera.core.AppsSource
import dev.tessera.core.AskedSource
import dev.tessera.core.ContactsSource
import dev.tessera.core.DateSource
import dev.tessera.core.ListSource
import dev.tessera.core.Own
import dev.tessera.core.PhotosSource
import dev.tessera.core.TextSource
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Asks for what a widget wants to know and brings the answer to the home screen. */
@Composable
fun AnswerEditor(widgetId: String, name: String, onDone: () -> Unit) {
    val graph = LocalContext.current.graph
    val scope = rememberCoroutineScope()
    var question by remember { mutableStateOf<Pair<AskedSource, JsonElement?>?>(null) }
    LaunchedEffect(widgetId, name) {
        val source = graph.store.get(widgetId)?.let { motionOf(it.json) }?.sources?.get(name) as? AskedSource ?: return@LaunchedEffect onDone()
        question = source to graph.store.answer(widgetId, name)
    }
    val (source, stored) = question ?: return
    AnswerDialog(source, stored, onDismiss = onDone) { answer ->
        scope.launch {
            graph.store.setAnswer(widgetId, name, answer)
            graph.home.updateAll(widgetId, mapOf(name to 0.0))
            onDone()
        }
    }
}

val AskedSource.question: String
    get() = label ?: when (this) {
        is TextSource -> "Text"
        is ListSource -> "List"
        is DateSource -> "Day"
        is PhotosSource -> "Photos"
        is AppsSource -> "Apps"
        is ContactsSource -> "People"
    }

/** What was filled in, in a few words. Null as long as there is nothing. */
fun summary(source: AskedSource, stored: JsonElement?): String? {
    fun names(key: String) = (stored as? JsonArray).orEmpty().mapNotNull { ((it as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull }
    fun text() = (stored as? JsonPrimitive)?.contentOrNull
    return when (source) {
        is TextSource -> text()
        is ListSource -> Own.lines(stored).joinToString { it.text }
        is DateSource -> text()?.let(Own::day)?.let { DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).format(it) }
        is PhotosSource -> (stored as? JsonArray).orEmpty().size.let { if (it == 0) null else if (it == 1) "1 photo" else "$it photos" }
        is AppsSource, is ContactsSource -> names("name").joinToString()
    }?.takeIf(String::isNotBlank)
}

@Composable
fun AnswerDialog(source: AskedSource, stored: JsonElement?, onDismiss: () -> Unit, onSave: (JsonElement) -> Unit) = when (source) {
    is TextSource -> TextQuestion(source.question, (stored as? JsonPrimitive)?.contentOrNull.orEmpty(), lines = 1, hint = null, onDismiss) { onSave(JsonPrimitive(it.trim())) }
    is ListSource -> {
        val lines = Own.lines(stored)
        TextQuestion(source.question, lines.joinToString("\n") { it.text }, lines = 5, hint = "One on each line", onDismiss) { text ->
            // What was ticked off stays so.
            val done = lines.filter { it.done }.map { it.text }.toMutableList()
            onSave(Own.write(text.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { Own.Line(it, done.remove(it)) }))
        }
    }
    is DateSource -> DateQuestion((stored as? JsonPrimitive)?.contentOrNull?.let(Own::day), onDismiss) { onSave(JsonPrimitive(it.toString())) }
    is PhotosSource -> PhotoQuestion(source.count.coerceIn(1, Own.MAX_ITEMS), onDismiss, onSave)
    is AppsSource -> AppQuestion(source.question, source.count.coerceIn(1, Own.MAX_ITEMS), stored as? JsonArray, onDismiss, onSave)
    is ContactsSource -> ContactQuestion(source.question, source.count.coerceIn(1, Own.MAX_ITEMS), stored as? JsonArray, onDismiss, onSave)
}

@Composable
private fun Question(title: String, onDismiss: () -> Unit, onSave: () -> Unit, content: @Composable () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = content,
    confirmButton = { TextButton(onClick = onSave) { Text("Save") } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
)

@Composable
private fun TextQuestion(title: String, start: String, lines: Int, hint: String?, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val text = rememberTextFieldState(start)
    Question(title, onDismiss, { onSave(text.text.toString()) }) {
        OutlinedTextField(
            text, Modifier.fillMaxWidth(), inputTransformation = InputTransformation.maxLength(Own.MAX_TEXT * lines),
            lineLimits = TextFieldLineLimits.MultiLine(lines, 10), supportingText = hint?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateQuestion(start: LocalDate?, onDismiss: () -> Unit, onSave: (LocalDate) -> Unit) {
    // The picker counts in days of Greenwich, wherever the phone is.
    val state = rememberDatePickerState((start ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), yearRange = 1900..2150)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { state.selectedDateMillis?.let { onSave(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) } }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { DatePicker(state) }
}

/** Android's own picker does the asking. */
@Composable
private fun PhotoQuestion(count: Int, onDismiss: () -> Unit, onSave: (JsonElement) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val onPicked = { photos: List<Uri> ->
        if (photos.isEmpty()) onDismiss()
        else scope.launch {
            val copies = photos.take(count).mapNotNull { context.graph.photos.add(it) }
            if (copies.isNotEmpty()) return@launch onSave(JsonArray(copies.map(::JsonPrimitive)))
            Toast.makeText(context, "These photos could not be opened", Toast.LENGTH_LONG).show()
            onDismiss()
        }
        Unit
    }
    val images = PickVisualMediaRequest(PickVisualMedia.ImageOnly)
    val one = rememberLauncherForActivityResult(PickVisualMedia()) { onPicked(listOfNotNull(it)) }
    val several = rememberLauncherForActivityResult(PickMultipleVisualMedia(count.coerceAtLeast(2))) { onPicked(it) }
    var isOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (isOpen) return@LaunchedEffect
        isOpen = true
        if (count == 1) one.launch(images) else several.launch(images)
    }
}

private class InstalledApp(val name: String, val address: String, private val load: () -> Drawable) {
    val icon by lazy { load().toBitmap(ICON, ICON).asImageBitmap() }

    private companion object {
        const val ICON = 96
    }
}

private fun installedApps(context: Context): List<InstalledApp> {
    val packages = context.packageManager
    return packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL).map {
        InstalledApp(it.loadLabel(packages).toString(), "${it.activityInfo.packageName}/${it.activityInfo.name}") { it.loadIcon(packages) }
    }.distinctBy { it.address }.sortedBy { it.name.lowercase() }
}

@Composable
private fun AppQuestion(title: String, count: Int, stored: JsonArray?, onDismiss: () -> Unit, onSave: (JsonElement) -> Unit) {
    val context = LocalContext.current
    val apps by produceState<List<InstalledApp>?>(null) { value = withContext(Dispatchers.IO) { installedApps(context) } }
    // In the order in which they were picked, which is the order in the widget.
    var picked by rememberSaveable { mutableStateOf(stored.orEmpty().mapNotNull { ((it as? JsonObject)?.get("app") as? JsonPrimitive)?.contentOrNull }) }
    val search = rememberTextFieldState()
    val save = {
        val names = apps.orEmpty().associate { it.address to it.name }
        onSave(JsonArray(picked.filter { it in names }.map { buildJsonObject { put("name", names[it]); put("app", it) } }))
    }
    Question("$title (${picked.size} of $count)", onDismiss, save) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(search, Modifier.fillMaxWidth(), lineLimits = TextFieldLineLimits.SingleLine, placeholder = { Text("Search") })
            LazyColumn(Modifier.heightIn(min = 240.dp, max = 420.dp)) {
                val wanted = search.text.trim().toString().lowercase()
                items(apps.orEmpty().filter { wanted in it.name.lowercase() }, { it.address }) { app ->
                    val place = picked.indexOf(app.address)
                    AppRow(app, place) {
                        picked = if (place >= 0) picked - app.address else if (count == 1) listOf(app.address) else if (picked.size < count) picked + app.address else picked
                    }
                }
            }
        }
    }
}

@Composable
private fun AppRow(app: InstalledApp, place: Int, onClick: () -> Unit) {
    val icon by produceState<ImageBitmap?>(null, app) { value = withContext(Dispatchers.IO) { app.icon } }
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Checkbox, onClick = onClick).semantics { selected = place >= 0 }.heightIn(min = 52.dp).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp)) { icon?.let { Image(it, contentDescription = null, Modifier.size(36.dp)) } }
        Text(app.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (place >= 0) Text("${place + 1}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
    }
}

/** Lets somebody pick one number out of the contacts. The app only gets to see that one, and so needs no permission. */
private object PickNumber : ActivityResultContract<Unit, Uri?>() {
    override fun createIntent(context: Context, input: Unit) = Intent(Intent.ACTION_PICK).setType(Phone.CONTENT_TYPE)
    override fun parseResult(resultCode: Int, intent: Intent?): Uri? = intent?.data.takeIf { resultCode == Activity.RESULT_OK }
}

@Composable
private fun ContactQuestion(title: String, count: Int, stored: JsonArray?, onDismiss: () -> Unit, onSave: (JsonElement) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun text(person: JsonElement, key: String) = ((person as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
    // Name and number, one after the other, because that can be kept while the contacts are open.
    var people by rememberSaveable { mutableStateOf(stored.orEmpty().flatMap { listOf(text(it, "name"), text(it, "number")) }) }
    val picker = rememberLauncherForActivityResult(PickNumber) { address ->
        if (address != null) scope.launch {
            val person = withContext(Dispatchers.IO) {
                context.contentResolver.query(address, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null)?.use {
                    if (it.moveToFirst()) listOf(it.getString(0).orEmpty(), it.getString(1).orEmpty()) else null
                }
            }
            if (person != null) people = people + person
        }
    }
    val rows = people.chunked(2)
    Question(title, onDismiss, { onSave(JsonArray(rows.map { (name, number) -> buildJsonObject { put("name", name); put("number", number) } })) }) {
        Column {
            rows.forEachIndexed { i, (name, number) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Hint(number)
                    }
                    IconButton(onClick = { people = (rows.take(i) + rows.drop(i + 1)).flatten() }) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = "Remove $name")
                    }
                }
            }
            if (rows.size < count) TextButton(onClick = {
                try {
                    picker.launch(Unit)
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(context, "There is no app for contacts on your phone", Toast.LENGTH_LONG).show()
                }
            }) { Text("Add a person") }
        }
    }
}
