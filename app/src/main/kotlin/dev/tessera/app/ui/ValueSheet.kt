package dev.tessera.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tessera.core.Card
import dev.tessera.core.JsonNode
import dev.tessera.core.PhotoCard
import dev.tessera.core.Slot
import dev.tessera.core.WidgetTemplate
import kotlinx.serialization.json.JsonPrimitive

internal val NumberKeyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done)

private fun Slot.title(card: Card): String = when (this) {
    Slot.VALUE -> if (card is PhotoCard) "Picture" else "Main value"
    Slot.LABEL -> "Heading"
    Slot.CAPTION -> "Caption"
    Slot.DELTA -> "Change"
    Slot.PROGRESS -> "Progress bar"
    Slot.CHART -> "Trend line"
    Slot.TRACK -> "Trend line over time"
    Slot.LIST -> "List"
}

private fun Slot.about(card: Card): String = when (this) {
    Slot.VALUE -> if (card is PhotoCard) "The photo at this address" else "The part that stands out"
    Slot.LABEL -> "The small text at the top"
    Slot.CAPTION -> "The small text below the value"
    Slot.DELTA -> "Green when it goes up, red when it goes down"
    Slot.PROGRESS -> "How far along it is"
    Slot.CHART -> "Drawn from the numbers in it"
    Slot.TRACK -> "Remembers this number from now on and draws how it moves"
    Slot.LIST -> "One line for each item"
}

/** What can be done with a value that was tapped. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ValueSheet(model: AppViewModel, node: JsonNode, template: WidgetTemplate, onDismiss: () -> Unit) {
    val shown = model.deckPage.mod(template.cards.size)
    val slots = remember(node, template, shown) { model.data.slots(node, shown) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ValueActions(
            node = node,
            slots = slots,
            card = template.cards[shown],
            place = if (template.cards.size > 1) "card ${shown + 1} of ${template.cards.size}" else "the widget",
            onShow = { onDismiss(); model.data.show(node, it, shown) },
            onAlert = { onDismiss(); model.data.open(DataPage.NewAlert(node)) },
        )
    }
}

@Composable
private fun ColumnScope.ValueActions(
    node: JsonNode,
    slots: List<Slot>,
    card: Card,
    place: String,
    onShow: (Slot) -> Unit,
    onAlert: () -> Unit,
) {
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics(mergeDescendants = true) { heading() }) {
            Text(node.name, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Text(node.summary, style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        Text(
            if (slots.isEmpty()) "There is no place for this on $place. Try another value." else "Show it on $place as",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        slots.forEach { slot -> Action(slot.title(card), slot.about(card)) { onShow(slot) } }
        if (node.isNumber) {
            HorizontalDivider(Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            Action("Alert me when…", "Get a notification when it passes a number you choose", onAlert)
        }
    }
}

private val JsonNode.isNumber: Boolean get() = (value as? JsonPrimitive)?.content?.toBigDecimalOrNull() != null

@Composable
private fun Action(title: String, about: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun AlertForm(model: AppViewModel, page: DataPage.NewAlert, modifier: Modifier = Modifier) {
    val data = model.data
    FormColumn(modifier) {
        Text("${page.node.name} is ${page.node.summary} now", style = MaterialTheme.typography.bodyLarge)
        Choice("Alert me when it is", AlertTest.entries, page.test, { it.title }) { data.type(page.copy(test = it)) }
        OutlinedTextField(
            value = page.limit,
            onValueChange = { data.type(page.copy(limit = it, problem = null)) },
            label = { Text("Number") },
            isError = page.problem != null,
            supportingText = page.problem?.let { { Text(it) } },
            singleLine = true,
            keyboardOptions = NumberKeyboard,
            modifier = Modifier.fillMaxWidth(),
        )
        Hint("It is checked each time the widget updates, and alerts once until the value moves back. Android may ask you to allow notifications.")
        Button(onClick = { data.addAlert(page) }, enabled = page.limit.isNotBlank()) { Text("Add alert") }
    }
}
