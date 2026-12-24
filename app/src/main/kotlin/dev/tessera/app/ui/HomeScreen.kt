package dev.tessera.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tessera.app.R
import dev.tessera.app.ui.ai.AiSheet

private enum class HomeSheet { NEW, DESCRIBE }

/** [onScan] is null on a phone without a camera. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    model: AppViewModel,
    snackbar: SnackbarHostState,
    onImport: () -> Unit,
    onScan: (() -> Unit)?,
    onCommunity: () -> Unit,
    onSettings: () -> Unit,
) {
    val widgets by model.widgets.collectAsStateWithLifecycle()
    val presets by model.presets.collectAsStateWithLifecycle()
    var sheet by rememberSaveable { mutableStateOf<HomeSheet?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Tessera", fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(onClick = onSettings) { Icon(painterResource(R.drawable.ic_settings), contentDescription = "Settings") }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { sheet = HomeSheet.NEW }) { Text("New widget") }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Gallery(
            saved = widgets,
            presets = presets,
            onPick = model::open,
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                // Room to scroll the last row clear of the button.
                bottom = padding.calculateBottomPadding() + 96.dp,
            ),
            modifier = Modifier.fillMaxSize(),
            onCommunity = onCommunity,
        )
    }

    when (sheet) {
        HomeSheet.NEW -> ModalBottomSheet(
            onDismissRequest = { sheet = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            NewWidgetChoices(
                onDescribe = { sheet = HomeSheet.DESCRIBE },
                onStart = { sheet = null; model.openNew() },
                onImport = { sheet = null; onImport() },
                onScan = onScan?.let { scan -> { sheet = null; scan() } },
            )
        }
        HomeSheet.DESCRIBE -> AiSheet(
            current = null,
            onResult = { json ->
                sheet = null
                // As a change to a new widget, so that the editor asks before it throws the answer away.
                model.openNew()
                model.edit(json)
            },
            onOpenSettings = onSettings,
            onDismiss = { sheet = null },
        )
        null -> {}
    }
}

@Composable
fun NewWidgetChoices(onDescribe: () -> Unit, onStart: () -> Unit, onImport: () -> Unit, onScan: (() -> Unit)?) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Text(
            "New widget",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
        )
        Choice("Describe it", "Say what you want to see, and AI writes the widget", onDescribe)
        Choice("Start with an example", "A small widget to change in the editor", onStart)
        Choice("Import", "Paste a template or a link to one", onImport)
        if (onScan != null) Choice("Scan a QR code", "Bring a widget over from another phone", onScan)
    }
}

@Composable
private fun Choice(title: String, text: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 24.dp, vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Hint(text)
    }
}

@Composable
fun ImportDialog(
    text: String,
    note: String?,
    onChange: (String?) -> Unit,
    onScan: (() -> Unit)?,
    onImport: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = { onChange(null) },
        title = { Text("Import a widget") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                note?.let { Hint(it, Modifier.padding(bottom = 8.dp)) }
                OutlinedTextField(
                    value = text,
                    onValueChange = onChange,
                    label = { Text("JSON or https:// link") },
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp).padding(top = 4.dp),
                )
                if (onScan != null) TextButton(onClick = onScan, contentPadding = PaddingValues(vertical = 8.dp)) { Text("Scan a QR code") }
            }
        },
        confirmButton = { TextButton(onClick = { onImport(text) }, enabled = text.isNotBlank()) { Text("Import") } },
        dismissButton = { TextButton(onClick = { onChange(null) }) { Text("Cancel") } },
    )
}
