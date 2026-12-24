package dev.tessera.app.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import dev.tessera.app.work.RefreshWorker
import dev.tessera.core.ImportLink
import dev.tessera.core.TemplateParser

class MainActivity : ComponentActivity() {
    private val model: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receive(intent)
        setContent { TesseraTheme { Screens(model) } }
    }

    /** Older versions of Android only count steps for an app that is open, so this is when those widgets catch up. */
    override fun onStart() {
        super.onStart()
        RefreshWorker.refreshDue(this)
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
    Intent.ACTION_VIEW -> dataString?.let(::textToImport)
    Intent.ACTION_SEND -> getStringExtra(Intent.EXTRA_TEXT)?.take(TemplateParser.MAX_LENGTH)
    else -> null
}

/** What the import dialog should show for a link or a scanned code, or null when there is no widget in it. */
internal fun textToImport(text: String): String? = when (val link = ImportLink.parse(text)) {
    is ImportLink.Inline -> link.json
    is ImportLink.Remote -> link.url
    null -> text.take(TemplateParser.MAX_LENGTH).takeIf { it.trimStart().startsWith("{") }
}
