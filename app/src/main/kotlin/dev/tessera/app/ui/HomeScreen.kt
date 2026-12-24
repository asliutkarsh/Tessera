package dev.tessera.app.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(model: AppViewModel, snackbar: SnackbarHostState) {
    val widgets by model.widgets.collectAsStateWithLifecycle()
    val presets by model.presets.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Tessera", fontWeight = FontWeight.SemiBold) },
                actions = { TextButton(onClick = { model.importText = "" }) { Text("Import") } },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = model::openNew) { Text("New widget") }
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
        )
    }
}

@Composable
fun ImportDialog(text: String, onChange: (String?) -> Unit, onImport: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = { onChange(null) },
        title = { Text("Import a widget") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = onChange,
                label = { Text("JSON or https:// link") },
                maxLines = 8,
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp).padding(top = 4.dp),
            )
        },
        confirmButton = { TextButton(onClick = { onImport(text) }, enabled = text.isNotBlank()) { Text("Import") } },
        dismissButton = { TextButton(onClick = { onChange(null) }) { Text("Cancel") } },
    )
}
