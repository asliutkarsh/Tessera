package dev.tessera.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tessera.app.R
import dev.tessera.app.data.SecretInfo
import dev.tessera.app.data.WidgetState
import dev.tessera.core.CalendarSource
import dev.tessera.core.CounterReset
import dev.tessera.core.CounterSource
import dev.tessera.core.DeviceSource
import dev.tessera.core.FeedSource
import dev.tessera.core.JsonNode
import dev.tessera.core.MetricCard
import dev.tessera.core.NetworkSource
import dev.tessera.core.RestSource
import dev.tessera.core.Source
import dev.tessera.core.SourceSnapshot
import dev.tessera.core.StaticSource
import dev.tessera.core.StepsSource
import dev.tessera.core.WeatherSource
import dev.tessera.core.WidgetTemplate
import dev.tessera.core.sampleData
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** The editor's Data tab: where a widget gets its values, and what it alerts about. */
@Composable
fun DataPanel(model: AppViewModel, template: WidgetTemplate, state: WidgetState?) {
    val data = model.data
    val keys by data.keys.collectAsStateWithLifecycle()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Hint(if (template.sources.isEmpty()) "This widget has no data yet" else "Open one to pick values from it", Modifier.weight(1f))
                FilledTonalButton(onClick = { data.open(DataPage.Kinds) }) { Text("Add data") }
            }
        }
        items(template.sources.entries.toList(), key = { it.key }) { (name, source) ->
            SourceCard(name, source, sourceStatus(model, name, source, state, keys), onOpen = { data.open(DataPage.Opened(name)) })
        }
        if (template.alerts.isNotEmpty()) {
            item { SectionTitle("Alerts", Modifier.padding(top = 12.dp)) }
            itemsIndexed(template.alerts) { index, alert -> AlertRow(alert.message, onRemove = { data.removeAlert(index) }) }
            item { NotificationsOff(model, template) }
        }
    }
}

/** Servers answer with a number, which only helps people who know the list. */
internal fun inPlainWords(problem: String): String = when (problem.removePrefix("HTTP ").toIntOrNull()) {
    null -> problem
    401, 403 -> "The service wants a key, or a different one"
    404, 410 -> "There is nothing at this address"
    429 -> "The service was asked too often. Try again later"
    in 500..599 -> "The service has a problem of its own. Try again later"
    else -> "The service did not accept this ($problem)"
}

/** What to say about a source, and the one thing the user can do about it. */
data class SourceStatus(val text: String, val isProblem: Boolean = false, val action: String? = null, val onAction: () -> Unit = {})

@Composable
fun sourceStatus(model: AppViewModel, name: String, source: Source, state: WidgetState?, keys: List<SecretInfo>?): SourceStatus {
    val data = model.data
    val alone = remember(name, source) { only(name, source) }
    val refused = remember(alone, model.access.version) { model.access.missing(alone).isNotEmpty() }
    val missingKey = remember(alone, keys) { keys?.let { data.missingKeys(alone, it).firstOrNull() } }
    val snapshot = state?.data?.get(name)
    val error = state?.errors?.get(name)?.let(::inPlainWords)
    return when {
        missingKey != null -> SourceStatus("Needs a key for ${missingKey.host}", isProblem = true, "Add key") {
            data.open(DataPage.Key(name, missingKey.host, missingKey.secret))
        }
        refused -> SourceStatus("Needs your permission", isProblem = true, "Allow") {
            model.access.ask(alone, explain = false, insist = true)
        }
        source is StaticSource -> SourceStatus("Saved in the widget")
        source is CounterSource -> SourceStatus(countText(source, snapshot?.data))
        error != null && snapshot != null -> SourceStatus("$error. Showing data from ${ago(snapshot)}", isProblem = true, "Fetch") { data.fetch(name) }
        error != null -> SourceStatus(error, isProblem = true, "Fetch") { data.fetch(name) }
        snapshot != null -> SourceStatus("Updated ${ago(snapshot)}", action = "Fetch") { data.fetch(name) }
        else -> SourceStatus("Never fetched", action = "Fetch") { data.fetch(name) }
    }
}

@Composable
private fun SourceCard(name: String, source: Source, status: SourceStatus, onOpen: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = "Open", onClick = onOpen)
                .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(source.origin, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                Text(
                    status.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (status.isProblem) scheme.error else scheme.onSurfaceVariant,
                )
            }
            if (status.isProblem && status.action != null) TextButton(onClick = status.onAction) { Text(status.action) }
            Icon(painterResource(R.drawable.ic_next), contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun AlertRow(message: String, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        // The value itself is not known here, and its place in the template would mean nothing to most people.
        Text(message.replace(Regex(""":?\s*\{\{.*?\}\}"""), "…"), modifier = Modifier.weight(1f))
        TextButton(onClick = onRemove) { Text("Remove") }
    }
}

@Composable
private fun NotificationsOff(model: AppViewModel, template: WidgetTemplate) {
    val alerts = remember(template) { alertsOnly(template) }
    val isOff = remember(alerts, model.access.version) { model.access.missing(alerts).isNotEmpty() }
    if (!isOff) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Notifications are off for this app, so alerts stay silent",
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { model.access.ask(alerts, explain = false, insist = true) }) { Text("Allow") }
    }
}

/** One source: what it returned, to pick values from. */
@Composable
fun SourcePage(model: AppViewModel, page: DataPage.Opened, template: WidgetTemplate, state: WidgetState?, modifier: Modifier = Modifier) {
    val source = template.sources[page.name] ?: return
    val keys by model.data.keys.collectAsStateWithLifecycle()
    val status = sourceStatus(model, page.name, source, state, keys)
    val real = if (source is StaticSource) source.data else state?.data?.get(page.name)?.data
    val shown = real ?: source.sampleData
    var picked by remember { mutableStateOf<JsonNode?>(null) }

    LaunchedEffect(page, shown, page.tree.opened) { shown?.let { page.tree.show(page.name, it) } }

    LazyColumn(modifier.fillMaxSize(), state = page.tree.list, contentPadding = PaddingValues(bottom = 24.dp)) {
        item { StatusRow(source, status, model.data.isWorking || model.isFetching) }
        if (source is CounterSource) {
            item { CounterTools(model, page.name, source, template, real) }
        }
        item {
            val cards = template.cards.size
            val state = when {
                shown == null -> "Fetch it once to see what it returns. "
                real == null -> "This is an example, not your data. "
                else -> ""
            }
            val pick = if (cards == 1) "Tap a value to show it on the widget."
            else "Tap a value to show it on card ${model.deckPage.mod(cards) + 1} of $cards. Tap the preview for the next card."
            Hint(state + pick, Modifier.padding(vertical = 8.dp))
        }
        if (shown != null) valueTree(page.tree, onPick = { picked = it })
    }

    picked?.let { node -> ValueSheet(model, node, template, onDismiss = { picked = null }) }
}

@Composable
fun RemoveDialog(data: DataEditor) {
    val removal = data.removal ?: return
    val uses = listOf(removal.uses.dropLast(1).joinToString(), removal.uses.last()).filter { it.isNotEmpty() }.joinToString(" and ")
    AlertDialog(
        onDismissRequest = data::keep,
        title = { Text("Remove ${removal.name}?") },
        text = { Text("It is used by $uses. What depends on it goes too, and Undo brings everything back.") },
        confirmButton = { TextButton(onClick = { data.remove(removal.name, isSure = true) }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = data::keep) { Text("Keep it") } },
    )
}

@Composable
private fun StatusRow(source: Source, status: SourceStatus, isBusy: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            Text(source.origin, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            Text(
                if (isBusy) "Fetching" else status.text,
                style = MaterialTheme.typography.bodySmall,
                color = if (status.isProblem && !isBusy) scheme.error else scheme.onSurfaceVariant,
            )
        }
        if (isBusy) CircularProgressIndicator(Modifier.padding(horizontal = 16.dp).size(20.dp), strokeWidth = 2.dp)
        else if (status.action != null) TextButton(onClick = status.onAction) { Text(status.action) }
    }
}

@Composable
private fun CounterTools(model: AppViewModel, name: String, source: CounterSource, template: WidgetTemplate, data: JsonElement?) {
    val count = data.number("value") ?: 0.0
    var typed by remember(count) { mutableStateOf(count.plain()) }
    val target = typed.trim().toDoubleOrNull()?.takeIf { it >= 0 }
    Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                label = { Text("Count now") },
                singleLine = true,
                isError = target == null,
                keyboardOptions = NumberKeyboard,
                modifier = Modifier.weight(1f),
            )
            FilledTonalButton(
                onClick = { target?.let { model.data.correct(source, count, it) } },
                enabled = target != null && target != count,
            ) { Text("Correct it") }
        }
        val shown = model.deckPage.mod(template.cards.size)
        val card = template.cards[shown]
        if (card is MetricCard && card.buttons.isEmpty()) {
            TextButton(onClick = { model.data.addCountButtons(name, shown) }) { Text("Add −1 and +1 buttons to the widget") }
        }
    }
}

private val Source.origin: String
    get() = when (this) {
        is RestSource -> listOfNotNull("Web API", host).joinToString()
        is FeedSource -> listOfNotNull("RSS feed", host).joinToString()
        is WeatherSource -> "Weather in $place"
        is CounterSource -> "Counter, " + when (resets) {
            CounterReset.DAILY -> "starts again every day"
            CounterReset.WEEKLY -> "starts again every week"
            CounterReset.MONTHLY -> "starts again every month"
            CounterReset.NEVER -> "keeps counting"
        }
        is StepsSource -> "Steps today, counted by this phone"
        is CalendarSource -> if (days == 1) "Calendar, today" else "Calendar, the next $days days"
        DeviceSource -> "Battery and next alarm of this phone"
        is StaticSource -> "Typed in"
    }

private fun countText(source: CounterSource, data: JsonElement?): String {
    val count = "Count now: " + (data.number("value") ?: 0.0).plain()
    return source.goal?.let { "$count of ${it.plain()}" } ?: count
}

private fun JsonElement?.number(key: String): Double? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.doubleOrNull

internal fun Double.plain(): String = if (this % 1.0 == 0.0) toLong().toString() else toString()

private fun ago(snapshot: SourceSnapshot): String {
    val minutes = (System.currentTimeMillis() - snapshot.fetchedAt) / 60_000
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 24 * 60 -> "${minutes / 60} h ago"
        minutes < 48 * 60 -> "yesterday"
        else -> "${minutes / (24 * 60)} days ago"
    }
}
