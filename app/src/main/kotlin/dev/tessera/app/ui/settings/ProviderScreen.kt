package dev.tessera.app.ui.settings

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.tessera.app.data.AiAccount
import dev.tessera.app.graph
import dev.tessera.app.ui.Hint
import dev.tessera.app.ui.LinkButton
import dev.tessera.app.ui.NoticeText
import dev.tessera.app.ui.ScrollingPage
import dev.tessera.app.ui.app
import dev.tessera.app.ui.rememberTyped
import dev.tessera.core.ai.AiClient
import dev.tessera.core.ai.AiModel
import dev.tessera.core.ai.AiProvider

@Composable
fun ProviderScreen(
    provider: AiProvider,
    onBack: () -> Unit,
    model: ProviderViewModel = viewModel(key = provider.name) {
        ProviderViewModel(provider, app.graph.aiAccounts, app.graph.aiClient)
    },
) {
    val activity = LocalActivity.current
    DisposableEffect(model) {
        onDispose { if (activity?.isChangingConfigurations != true) model.forgetTyped() }
    }
    val settings by model.settings.collectAsStateWithLifecycle()
    val account = settings?.accounts?.find { it.provider == provider }
    ScrollingPage(provider.title, onBack) {
        // Until then it is not known whether there is a key.
        if (settings == null) return@ScrollingPage
        if (provider == AiProvider.CHATGPT) ChatGptSection(model, account)
        else KeySection(model, account)

        if (account != null && settings?.selected != provider) {
            OutlinedButton(onClick = model::use) { Text("Use this one") }
        }
        provider.notes.forEach { Hint(it) }
    }
    model.models?.let { ModelDialog(it, onPick = model::pick, onDismiss = { model.models = null }) }
}

@Composable
private fun KeySection(model: ProviderViewModel, account: AiAccount?) {
    val hasKey = account != null
    // Above the key field, so that it is read before a key is saved.
    if (model.provider == AiProvider.OPENCODE_GO) {
        Text("OpenCode means Go for coding agents, which Tessera is not, and it watches how Go is used.")
    }
    if (hasKey) Text("A key is saved on this phone.")
    AiClient.keyPage(model.provider)?.let { LinkButton(if (hasKey) "Manage your keys" else "Get a key", it) }
    KeyField({ model.key }, { model.key = it }, if (hasKey) "New key, to replace it" else "Key")
    if (model.provider == AiProvider.AZURE) {
        OutlinedTextField(
            state = rememberTyped({ model.endpoint }) { model.endpoint = it },
            label = { Text("Address") },
            placeholder = { Text("https://") },
            supportingText = { Text("Copy it from the Azure portal. For Claude, take the one with /anthropic in it.") },
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    val canAsk = (hasKey || model.key.isNotBlank()) && (model.provider != AiProvider.AZURE || model.endpoint.isNotBlank())
    ModelField(model, canAsk)
    Actions(model, canAsk, account)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Actions(model: ProviderViewModel, canAsk: Boolean, account: AiAccount?) {
    var confirming by remember { mutableStateOf(false) }
    val ready = canAsk && model.model.isNotBlank() && model.work == null
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = model::save, enabled = ready && model.differsFrom(account)) { Text("Save") }
        OutlinedButton(onClick = model::test, enabled = ready) { Text(if (model.work == ProviderViewModel.Work.TESTING) "Testing" else "Test") }
        if (account != null && model.provider != AiProvider.CHATGPT) {
            TextButton(onClick = { confirming = true }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
        }
    }
    model.notice?.let { NoticeText(it) }
    if (confirming) {
        ConfirmDialog(
            title = "Remove this key?",
            text = "It is deleted from this phone. You can make a new one with ${model.provider.title} at any time.",
            action = "Remove",
            onConfirm = model::remove,
            onDismiss = { confirming = false },
        )
    }
}

@Composable
internal fun ModelField(model: ProviderViewModel, canAsk: Boolean) {
    val isAzure = model.provider == AiProvider.AZURE
    OutlinedTextField(
        state = rememberTyped({ model.model }) { model.model = it },
        label = { Text(if (isAzure) "Deployment" else "Model") },
        supportingText = if (isAzure) ({ Text("The name you gave the model when you deployed it") }) else null,
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        trailingIcon = if (isAzure) null else ({
            if (model.work == ProviderViewModel.Work.LOADING_MODELS) {
                CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = "Loading models" }, strokeWidth = 2.dp)
            } else {
                TextButton(onClick = model::loadModels, enabled = canAsk && model.work == null) { Text("Choose") }
            }
        }),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Hides what is typed, and keeps the keyboard from learning it. */
@Composable
internal fun KeyField(text: () -> String, onChange: (String) -> Unit, label: String) {
    OutlinedSecureTextField(
        state = rememberTyped(text, onChange),
        label = { Text(label) },
        textObfuscationMode = TextObfuscationMode.Hidden,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun ModelDialog(models: List<AiModel>, onPick: (AiModel) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose a model") },
        text = {
            LazyColumn {
                items(models) { model ->
                    Column(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(model) }.heightIn(min = 48.dp).padding(vertical = 8.dp),
                    ) {
                        Text(model.name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        listOfNotNull(model.id.takeIf { it != model.name }, model.note).forEach { Hint(it) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
internal fun ConfirmDialog(title: String, text: String, action: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onConfirm() }) { Text(action, color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private const val OPUS_RETENTION = "Anthropic keeps requests to Claude Opus 5.6 for 30 days."

private val AiProvider.notes: List<String>
    get() = when (this) {
        AiProvider.OPENCODE_GO -> listOf(
            "Requests count towards your OpenCode Go allowance.",
            "OpenCode's free models only work inside OpenCode. To use one, copy the request into OpenCode: tap the line about the AI under your description.",
        )
        AiProvider.OPENCODE -> listOf(
            "Requests are paid from your OpenCode balance. $OPUS_RETENTION",
            "OpenCode's free models only work inside OpenCode. To use one, copy the request into OpenCode: tap the line about the AI under your description.",
        )
        AiProvider.GEMINI -> listOf(
            "On the free tier, Google may use what you send to improve its products. On the paid tier, requests cost money on your Google account.",
        )
        AiProvider.ANTHROPIC -> listOf("Requests cost money on your Anthropic account. $OPUS_RETENTION")
        AiProvider.AZURE -> listOf("Requests cost money on your Azure subscription. $OPUS_RETENTION")
        AiProvider.CHATGPT -> listOf("Tessera charges nothing. Requests count towards the limits of your ChatGPT plan.")
        AiProvider.OPENAI -> listOf("Requests cost money on your OpenAI account, apart from any ChatGPT plan.")
    }
