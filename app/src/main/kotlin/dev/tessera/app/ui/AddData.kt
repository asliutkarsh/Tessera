package dev.tessera.app.ui

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tessera.app.R
import dev.tessera.core.CounterReset
import dev.tessera.core.Units

@Composable
fun KindList(onPick: (SourceKind) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        SourceKind.entries.forEach { kind ->
            Row(
                Modifier.fillMaxWidth()
                    .clickable(role = Role.Button) { onPick(kind) }
                    .heightIn(min = 64.dp)
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(kind.title, style = MaterialTheme.typography.bodyLarge)
                    Text(kind.about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(
                    painterResource(R.drawable.ic_next),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** Asks only for what one kind of source needs. */
@Composable
fun SourceForm(model: AppViewModel, form: DataPage.Form, modifier: Modifier = Modifier) {
    val data = model.data
    val isBusy = data.isWorking
    val submit = { if (!isBusy) data.add(form) }
    fun change(edited: DataPage.Form) = data.type(edited.copy(problem = null))

    FormColumn(modifier) {
        when (form.kind) {
            SourceKind.API -> {
                TextInput("Address", form.text, { change(form.copy(text = it)) }, "https://api.example.com/prices", KeyboardType.Uri, submit)
                KeySwitch(form.key != null) { change(form.copy(key = if (it) KeyUse() else null)) }
                form.key?.let { key -> KeyFields(model, key, submit) { change(form.copy(key = it)) } }
            }
            SourceKind.FEED ->
                TextInput("Address of the feed", form.text, { change(form.copy(text = it)) }, "https://example.com/feed.xml", KeyboardType.Uri, submit)
            SourceKind.WEATHER -> {
                TextInput("City or town", form.text, { change(form.copy(text = it)) }, "Pune", onDone = submit)
                Choice("Units", Units.entries, form.units, { if (it == Units.METRIC) "°C, km/h" else "°F, mph" }) { change(form.copy(units = it)) }
            }
            SourceKind.COUNTER -> {
                TextInput("What do you count?", form.text, { change(form.copy(text = it)) }, "Glasses of water", onDone = submit)
                NumberInput("Goal, if there is one", form.goal, submit) { change(form.copy(goal = it)) }
                Choice("Start again at zero", CounterReset.entries, form.resets, { it.title }) { change(form.copy(resets = it)) }
                Hint("Widgets that count the same thing share one count.")
            }
            SourceKind.STEPS -> {
                NumberInput("Goal for a day", form.goal, submit) { change(form.copy(goal = it)) }
                Hint("Your phone counts the steps, and they stay on it. Android may ask you to allow physical activity.")
                stepsNote(Build.VERSION.SDK_INT)?.let { Hint(it) }
            }
            SourceKind.CALENDAR ->
                Hint("Shows the events of today and tomorrow. They stay on this phone. Android may ask you to allow the calendar.")
        }
        form.problem?.let { problem ->
            Text(
                problem,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        val isLookup = form.kind in setOf(SourceKind.API, SourceKind.FEED, SourceKind.WEATHER)
        val needsText = isLookup || form.kind == SourceKind.COUNTER
        Button(onClick = submit, enabled = !isBusy && !(needsText && form.text.isBlank())) {
            if (isBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else Text(if (isLookup) "Look it up" else "Add")
        }
    }
}

/** Android 9 stopped telling apps in the background about steps, and only since Android 12 is there a way around it. */
internal fun stepsNote(sdk: Int): String? =
    if (sdk in Build.VERSION_CODES.P..Build.VERSION_CODES.R) "On this version of Android, your steps are only read while the app is open." else null

private val CounterReset.title: String
    get() = when (this) {
        CounterReset.DAILY -> "Daily"
        CounterReset.WEEKLY -> "Weekly"
        CounterReset.MONTHLY -> "Monthly"
        CounterReset.NEVER -> "Never"
    }

@Composable
private fun KeySwitch(isOn: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(isOn, role = Role.Switch, onValueChange = onChange).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Use a key", style = MaterialTheme.typography.bodyLarge)
            Text("Some services give you one when you sign up", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = isOn, onCheckedChange = null)
    }
}

@Composable
private fun KeyFields(model: AppViewModel, key: KeyUse, onDone: () -> Unit, onChange: (KeyUse) -> Unit) {
    val saved by model.data.keys.collectAsStateWithLifecycle()
    Choice("The service wants it", listOf(false, true), key.inAddress, { if (it) "In the address" else "As a header" }) {
        onChange(key.copy(inAddress = it))
    }
    TextInput("Name", key.name, { onChange(key.copy(name = it)) }, if (key.inAddress) "api_key" else "X-Api-Key", KeyboardType.Ascii)
    KeyInput(key.value, onDone) { onChange(key.copy(value = it)) }
    if (!saved.isNullOrEmpty()) Hint("If you have saved a key for this service before, leave the key empty to use that one.")
    KeyPromise()
}

@Composable
private fun KeyPromise() = Hint("The key is stored encrypted on this phone and only sent to this service. It is never part of a widget you share.")

/** Adds a key that a template refers to but does not contain. */
@Composable
fun KeyPage(model: AppViewModel, page: DataPage.Key, modifier: Modifier = Modifier) {
    val save = { model.data.saveKey(page) }
    FormColumn(modifier) {
        Text("This widget needs your own key for ${page.host}. The service gives you one when you sign up.")
        KeyInput(page.value, onDone = { if (page.value.isNotBlank()) save() }) { model.data.type(page.copy(value = it)) }
        KeyPromise()
        Button(onClick = save, enabled = page.value.isNotBlank() && !model.data.isWorking) { Text("Save key") }
    }
}

@Composable
internal fun FormColumn(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
    content = content,
)

@Composable
private fun KeyInput(value: String, onDone: () -> Unit, onChange: (String) -> Unit) =
    TextInput("Key", value, onChange, keyboard = KeyboardType.Password, onDone = onDone, shownAs = PasswordVisualTransformation())

@Composable
private fun NumberInput(label: String, value: String, onDone: () -> Unit, onChange: (String) -> Unit) =
    TextInput(label, value, onChange, keyboard = KeyboardType.Decimal, onDone = onDone)

@Composable
private fun TextInput(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    example: String? = null,
    keyboard: KeyboardType = KeyboardType.Text,
    onDone: (() -> Unit)? = null,
    shownAs: VisualTransformation = VisualTransformation.None,
) = OutlinedTextField(
    value = value,
    onValueChange = onChange,
    label = { Text(label) },
    placeholder = example?.let { { Text(it) } },
    singleLine = true,
    visualTransformation = shownAs,
    keyboardOptions = KeyboardOptions(
        capitalization = if (keyboard == KeyboardType.Text) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
        autoCorrectEnabled = false,
        keyboardType = keyboard,
        imeAction = if (onDone == null) ImeAction.Next else ImeAction.Go,
    ),
    keyboardActions = KeyboardActions(onGo = { onDone?.invoke() }),
    modifier = Modifier.fillMaxWidth(),
)
