package dev.tessera.app.ui.settings

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tessera.app.data.AiSettings
import dev.tessera.app.graph
import dev.tessera.app.ui.Hint
import dev.tessera.app.ui.LinkButton
import dev.tessera.app.ui.PageRow
import dev.tessera.app.ui.ScrollingPage
import dev.tessera.app.ui.SectionTitle
import dev.tessera.core.ai.AiProvider

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onProvider: (AiProvider) -> Unit,
    onLicences: () -> Unit,
    onWidget: (Uri) -> Unit,
) {
    val context = LocalContext.current
    val graph = context.graph
    val ai by graph.aiAccounts.settings.collectAsStateWithLifecycle(AiSettings())

    ScrollingPage("Settings", onBack) {
        SectionTitle("AI providers")
        Hint("This is who draws your widgets. Pick a service you have an account with.")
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
        FilesSection(onWidget)

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SectionTitle("About")
        val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
        Text("Tessera $version")
        LinkButton("Weather data by Open-Meteo.com", "https://open-meteo.com/")
        PageRow("Open-source licences", "The libraries and icons inside Tessera", onClick = onLicences)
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
