package dev.tessera.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tessera.app.data.AiSettings
import dev.tessera.app.data.AppSettings
import dev.tessera.app.graph
import dev.tessera.app.ui.Hint
import dev.tessera.app.ui.LinkButton
import dev.tessera.app.ui.PageRow
import dev.tessera.app.ui.ScrollingPage
import dev.tessera.app.ui.SectionTitle
import dev.tessera.core.ai.AiProvider

@Composable
fun SettingsScreen(
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onProvider: (AiProvider) -> Unit,
    onKeys: () -> Unit,
    onLicences: () -> Unit,
) {
    val context = LocalContext.current
    val graph = context.graph
    val ai by graph.aiAccounts.settings.collectAsStateWithLifecycle(AiSettings())
    val secrets by graph.vault.secrets.collectAsStateWithLifecycle(emptyList())
    val galleryUrl by graph.settings.galleryUrl.collectAsStateWithLifecycle()

    ScrollingPage("Settings", onBack, snackbar) {
        SectionTitle("AI providers")
        Hint("AI can write a widget from a description. Pick a service you have an account with.")
        Column {
            AiProvider.entries.forEach { provider ->
                val account = ai.accounts.find { it.provider == provider }
                PageRow(
                    title = provider.title,
                    text = account?.run { listOfNotNull(label, model).joinToString(" · ") } ?: provider.summary,
                    mark = when {
                        account == null -> null
                        provider == ai.selected -> "In use"
                        else -> "Ready"
                    },
                    onClick = { onProvider(provider) },
                )
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SectionTitle("Templates")
        PageRow(
            title = "Keys for templates",
            text = if (secrets.isEmpty()) "For services that ask for a key or a token" else secrets.joinToString { it.name },
            onClick = onKeys,
        )

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SectionTitle("Community gallery")
        GalleryAddress(galleryUrl, graph.settings::setGalleryUrl)

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SectionTitle("About")
        val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
        Text("Tessera $version")
        LinkButton("Weather data by Open-Meteo.com", "https://open-meteo.com/")
        PageRow("Open-source licences", "The libraries inside Tessera", onClick = onLicences)
    }
}

@Composable
private fun GalleryAddress(saved: String, onSave: (String) -> Unit) {
    var url by rememberSaveable(saved) { mutableStateOf(saved) }
    val wanted = url.trim()
    val usable = wanted.isEmpty() || (wanted.startsWith("https://") && ' ' !in wanted)
    OutlinedTextField(
        value = url,
        onValueChange = { url = it },
        label = { Text("Address of the gallery") },
        placeholder = { Text("https://") },
        supportingText = { Text(if (usable) "A link to an index.json file. Empty for none." else "This has to start with https://") },
        isError = !usable,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth(),
    )
    if (wanted != saved) Button(onClick = { onSave(wanted) }, enabled = usable) { Text("Save address") }
    else if (saved != AppSettings.TESSERA_GALLERY) {
        TextButton(onClick = { onSave(AppSettings.TESSERA_GALLERY) }) { Text("Use Tessera's own gallery") }
    }
}

private val AiProvider.summary: String
    get() = when (this) {
        AiProvider.OPENCODE_GO -> "A subscription meant for coding agents"
        AiProvider.OPENCODE -> "Your OpenCode balance"
        AiProvider.GEMINI -> "Google's models, with a free tier"
        AiProvider.ANTHROPIC -> "Claude, billed by use"
        AiProvider.AZURE -> "Models you deployed on Azure"
        AiProvider.CHATGPT -> "The ChatGPT plan you already have"
        AiProvider.OPENAI -> "GPT, billed by use"
    }
