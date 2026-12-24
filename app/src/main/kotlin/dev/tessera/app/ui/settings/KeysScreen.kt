package dev.tessera.app.ui.settings

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.tessera.app.data.SecretInfo
import dev.tessera.app.data.Vault
import dev.tessera.app.graph
import dev.tessera.app.ui.Hint
import dev.tessera.app.ui.ScrollingPage
import dev.tessera.app.ui.SectionTitle
import dev.tessera.app.ui.app
import dev.tessera.core.Secret
import dev.tessera.core.Secrets
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Keys that templates refer to by name. What is typed stays in memory only. */
class KeysViewModel(private val vault: Vault) : ViewModel() {
    val secrets: StateFlow<List<SecretInfo>> = vault.secrets.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    var name by mutableStateOf("")
    var website by mutableStateOf("")
    var value by mutableStateOf("")

    val isNameUsable: Boolean get() = Secrets.NAME.matches(name.trim())

    /** People paste whole addresses. Only the host counts, written the way requests write it. */
    val host: String?
        get() = website.trim().takeIf { it.isNotEmpty() && ' ' !in it }
            ?.let { "https://" + it.substringAfter("://") }?.toHttpUrlOrNull()?.host?.takeIf { '.' in it }

    fun save() {
        val secret = Secret(name.trim(), host ?: return, value.trim())
        if (!isNameUsable || secret.value.isEmpty()) return
        viewModelScope.launch {
            vault.save(secret)
            clear()
        }
    }

    fun delete(name: String) {
        viewModelScope.launch { vault.delete(name) }
    }

    fun clear() {
        name = ""
        website = ""
        value = ""
    }
}

@Composable
fun KeysScreen(
    onBack: () -> Unit,
    model: KeysViewModel = viewModel { KeysViewModel(app.graph.vault) },
) {
    val activity = LocalActivity.current
    DisposableEffect(model) {
        onDispose { if (activity?.isChangingConfigurations != true) model.clear() }
    }
    val secrets by model.secrets.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<String?>(null) }
    ScrollingPage("Keys for templates", onBack) {
        Hint("Some services want a key. Save it here and write {{ secret.name }} in the address or a header of a source. The key stays on this phone, and it is left out when you share a widget.")
        if (secrets.isNotEmpty()) {
            Column {
                secrets.forEach { secret ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(secret.name, style = MaterialTheme.typography.bodyLarge)
                            Hint("Only for ${secret.host}")
                        }
                        TextButton(onClick = { deleting = secret.name }, Modifier.semantics { contentDescription = "Delete ${secret.name}" }) {
                            Text("Delete")
                        }
                    }
                }
            }
            HorizontalDivider()
        }
        SectionTitle("Add a key")
        val nameError = model.name.isNotBlank() && !model.isNameUsable
        OutlinedTextField(
            value = model.name,
            onValueChange = { model.name = it },
            label = { Text("Name") },
            supportingText = {
                Text(
                    when {
                        nameError -> "Use small letters, digits and _, and start with a letter"
                        secrets.any { it.name == model.name.trim() } -> "This replaces the key you have under this name"
                        else -> "What templates call it, such as weather_key"
                    },
                )
            },
            isError = nameError,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = model.website,
            onValueChange = { model.website = it },
            label = { Text("Website") },
            supportingText = {
                Text(model.host?.let { "The key is only ever sent to $it" } ?: "The one website that gets this key, such as api.example.com")
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
        KeyField(model.value, { model.value = it }, "Key")
        Button(
            onClick = model::save,
            enabled = model.isNameUsable && model.host != null && model.value.isNotBlank(),
            modifier = Modifier.padding(top = 4.dp),
        ) { Text("Save key") }
    }
    deleting?.let { name ->
        ConfirmDialog(
            title = "Delete the key $name?",
            text = "Widgets that use it stop updating until you add it again.",
            action = "Delete",
            onConfirm = { model.delete(name) },
            onDismiss = { deleting = null },
        )
    }
}
