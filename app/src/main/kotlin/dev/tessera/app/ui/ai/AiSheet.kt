package dev.tessera.app.ui.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.tessera.app.data.AiAccount
import dev.tessera.app.data.AiSettings
import dev.tessera.app.graph
import dev.tessera.app.ui.CHATGPT_USAGE
import dev.tessera.app.ui.Hint
import dev.tessera.app.ui.LinkButton
import dev.tessera.app.ui.NoticeText
import dev.tessera.app.ui.app
import dev.tessera.core.ai.AiProvider
import dev.tessera.core.ai.WidgetWriter

/** "Describe your widget". [current] is the template to change, or null to start a new one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiSheet(current: String?, onResult: (json: String) -> Unit, onOpenSettings: () -> Unit, onDismiss: () -> Unit) {
    val model = viewModel(key = if (current == null) "describe" else "change") {
        AiViewModel(app.graph.aiAccounts, app.graph.aiClient, app.graph.fetcher, createSavedStateHandle())
    }
    LaunchedEffect(model.answer) {
        model.answer?.let {
            model.finish()
            onResult(it)
            onDismiss()
        }
    }
    ModalBottomSheet(
        onDismissRequest = {
            model.cancel()
            onDismiss()
        },
        // A stray swipe must not throw away an answer that is being paid for.
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true) { it != SheetValue.Hidden || model.step == null },
    ) {
        AiSheetContent(model, current, onOpenSettings)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiSheetContent(model: AiViewModel, current: String?, onOpenSettings: () -> Unit) {
    val settings by model.settings.collectAsStateWithLifecycle()
    val working = model.step != null
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
    ) {
        Text(
            if (current == null) "Describe your widget" else "Change this widget",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        OutlinedTextField(
            value = model.request,
            onValueChange = model::describe,
            enabled = !working,
            label = { Text(if (current == null) "What should it show?" else "What should be different?") },
            minLines = 3,
            maxLines = 8,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth(),
        )
        if (model.request.isBlank()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                (if (current == null) NEW_IDEAS else CHANGE_IDEAS).forEach { idea ->
                    SuggestionChip(onClick = { model.describe(idea) }, label = { Text(idea, Modifier.padding(vertical = 10.dp)) })
                }
            }
        }
        // "ChatGPT", not "ChatGPT plan".
        val receiver = settings?.current?.provider?.title?.substringBefore(' ')
        if (!working) model.addresses.forEach { (url, lookup) ->
            LookupCard(url, lookup, receiver, onLookUp = { model.lookUp(url) }, onLeaveOut = { model.leaveOut(url) })
        }
        settings?.let {
            ProviderLine(it, enabled = !working, model::select, onOpenSettings = { model.forgetProblem(); onOpenSettings() })
        }
        when {
            model.step != null -> Progress(model.step == WidgetWriter.Step.FIXING, model::cancel)
            settings?.current != null -> Button(
                onClick = { model.write(current) },
                enabled = model.request.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) { Text(if (current == null) "Write the widget" else "Make the change") }
        }
        model.problem?.let { NoticeText(it) }
        if (!working) {
            HorizontalDivider()
            AnotherApp(model, current)
        }
    }
}

/** Nothing is fetched until the user has seen where the response goes. */
@Composable
private fun LookupCard(url: String, lookup: Lookup?, receiver: String?, onLookUp: () -> Unit, onLeaveOut: () -> Unit) {
    val host = Uri.parse(url).host ?: return
    val goesTo = if (receiver == null) "goes into your prompt" else "is sent to $receiver"
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
            Text(
                when (lookup) {
                    null -> "Look up $host first?"
                    Lookup.Loading -> "Looking up $host"
                    is Lookup.Found -> "Looked up $host"
                    is Lookup.Failed -> "Could not look up $host. ${lookup.message}"
                },
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Hint(
                when (lookup) {
                    null, Lookup.Loading -> "Then the AI works with the real data instead of guessing. The response $goesTo."
                    is Lookup.Found -> "The response $goesTo with your description."
                    is Lookup.Failed -> "You can go on without it, but the AI has to guess what the data looks like."
                },
            )
            if (KEY_IN_ADDRESS.containsMatchIn(url)) {
                Hint("The key in this address is not sent. Save it in settings, under Keys for templates, for the widget to use.", Modifier.padding(top = 4.dp))
            }
            when (lookup) {
                null -> TextButton(onClick = onLookUp, Modifier.align(Alignment.End)) { Text("Look up") }
                Lookup.Loading -> CircularProgressIndicator(Modifier.align(Alignment.End).padding(14.dp).size(20.dp), strokeWidth = 2.dp)
                is Lookup.Found -> TextButton(onClick = onLeaveOut, Modifier.align(Alignment.End)) { Text("Leave out") }
                is Lookup.Failed -> TextButton(onClick = onLookUp, Modifier.align(Alignment.End)) { Text("Try again") }
            }
        }
    }
}

@Composable
private fun ProviderLine(settings: AiSettings, enabled: Boolean, onSelect: (AiProvider) -> Unit, onOpenSettings: () -> Unit) {
    val current = settings.current
    if (current == null) {
        Hint("To have it written here, connect an AI provider with a key of your own or your ChatGPT plan.")
        Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Set up AI") }
        return
    }
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                if (current.provider == AiProvider.CHATGPT) "Using ChatGPT plan" else current.provider.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Hint(current.model)
        }
        if (current.provider == AiProvider.CHATGPT) LinkButton("Manage usage", CHATGPT_USAGE, Modifier.padding(horizontal = 8.dp))
        Box {
            TextButton(onClick = { open = true }, enabled = enabled) { Text("Change") }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                settings.accounts.filter { it.provider != current.provider }.forEach { account ->
                    DropdownMenuItem(text = { AccountName(account) }, onClick = { open = false; onSelect(account.provider) })
                }
                DropdownMenuItem(text = { Text("Other models and providers") }, onClick = { open = false; onOpenSettings() })
            }
        }
    }
}

@Composable
private fun AccountName(account: AiAccount) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(account.provider.title)
        Hint(account.model)
    }
}

@Composable
private fun Progress(isFixing: Boolean, onCancel: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.heightIn(min = 52.dp)) {
        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
        Text(
            if (isFixing) "Checking and fixing" else "Writing",
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        TextButton(onClick = onCancel) { Text("Cancel") }
    }
}

/** The way without any key: the user carries the prompt and the answer. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnotherApp(model: AiViewModel, current: String?) {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    var copied by rememberSaveable(model.request) { mutableStateOf(false) }
    val isReadable = remember(current) { model.canHandOver(current) }
    if (!open) {
        TextButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text("Use another AI app") }
        return
    }
    Text("Use another AI app", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    Hint("This needs no key. Copy the prompt, paste it into any AI app, then copy its whole answer and come back here.")
    Hint("OpenCode's free models only work inside OpenCode. Copy the prompt, run it there, and paste the answer here.")
    if (!isReadable) Hint("Fix the JSON of this widget in the editor first.")
    else if (model.request.isBlank()) Hint("Say above what you want first.")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = {
                context.clipboard.setPrimaryClip(ClipData.newPlainText("Prompt", model.prompt(current)))
                copied = true
            },
            enabled = isReadable && model.request.isNotBlank(),
        ) { Text(if (copied) "Prompt copied" else "Copy prompt") }
        OutlinedButton(
            onClick = { model.paste(context.clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty(), current) },
            enabled = isReadable,
        ) { Text("Paste the answer") }
    }
}

private val Context.clipboard get() = getSystemService(ClipboardManager::class.java)

private val KEY_IN_ADDRESS = Regex("""[?&][^=&]*(key|token|secret|password)=""", RegexOption.IGNORE_CASE)

private val NEW_IDEAS = listOf(
    "The weather in Pune with the chance of rain",
    "Glasses of water today, with a button to add one",
    "Bitcoin in rupees with a line for the week",
    "My next three meetings",
)

private val CHANGE_IDEAS = listOf(
    "Turn the number red when it drops",
    "Add a chart of the last week",
    "Tell me when it goes above 100",
)
