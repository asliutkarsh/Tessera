package dev.tessera.app.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import dev.tessera.core.ImportLink
import dev.tessera.core.TemplateParser

class MainActivity : ComponentActivity() {
    private val model: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receive(intent)
        setContent {
            TesseraTheme {
                val snackbar = remember { SnackbarHostState() }
                LaunchedEffect(Unit) { model.messages.collect { snackbar.showSnackbar(it) } }
                val draft = model.draft
                if (draft == null) HomeScreen(model, snackbar) else EditorScreen(model, draft, snackbar)
                model.importText?.let { ImportDialog(it, { text -> model.importText = text }, model::import) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    /** Anything from outside goes through the import dialog, so it never replaces open work or downloads by itself. */
    private fun receive(intent: Intent) {
        intent.textToImport()?.let { model.importText = it }
    }
}

internal fun Intent.textToImport(): String? = when (action) {
    Intent.ACTION_VIEW -> when (val link = dataString?.let(ImportLink::parse)) {
        is ImportLink.Inline -> link.json
        is ImportLink.Remote -> link.url
        null -> null
    }
    Intent.ACTION_SEND -> getStringExtra(Intent.EXTRA_TEXT)?.take(TemplateParser.MAX_LENGTH)
    else -> null
}
