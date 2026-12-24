package dev.tessera.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.tessera.app.widget.Palette
import dev.tessera.core.FontChoice
import dev.tessera.core.Theme
import dev.tessera.core.ThemeMode
import dev.tessera.core.WeightChoice
import kotlin.math.roundToInt

private val ACCENTS = listOf(
    "#7CFFB2" to "Mint", "#A5B4FC" to "Periwinkle", "#67E8F9" to "Cyan", "#F5C451" to "Gold",
    "#FDA4AF" to "Rose", "#F9A8D4" to "Pink", "#2563EB" to "Blue", "#EA580C" to "Orange",
)

/** Edits the theme by rewriting it in the JSON, so both tabs always describe the same widget. */
@Composable
fun StylePanel(theme: Theme, onChange: (Theme) -> Unit, onPickPhoto: (() -> Unit)?, modifier: Modifier = Modifier) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (onPickPhoto != null) {
            OutlinedButton(onClick = onPickPhoto) { Text("Choose photo") }
        }
        Choice("Background", ThemeMode.entries, theme.mode, { it.name.label() }) { onChange(theme.copy(mode = it)) }
        AccentPicker(theme.accent) { onChange(theme.copy(accent = it)) }
        Choice("Font", FontChoice.entries, theme.font, { it.name.label() }) { onChange(theme.copy(font = it)) }
        Choice("Weight", WeightChoice.entries, theme.weight, { it.name.label() }) { onChange(theme.copy(weight = it)) }
        Amount("Corner radius", theme.radius, 0..48) { onChange(theme.copy(radius = it)) }
        Amount("Padding", theme.padding, 0..32) { onChange(theme.copy(padding = it)) }
    }
}

private fun String.label() = if (this == "OLED") this else lowercase().replaceFirstChar(Char::uppercase)

@Composable
private fun Label(text: String) =
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Chips move to a second line when large text needs the room. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> Choice(label: String, options: List<T>, selected: T, name: (T) -> String, onSelect: (T) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Label(label)
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { option ->
                FilterChip(
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    label = { Text(name(option)) },
                    modifier = Modifier.semantics { role = Role.RadioButton },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccentPicker(accent: String, onSelect: (String) -> Unit) {
    val context = LocalContext.current
    val dynamic = remember(context) { Palette.dynamicAccent(context, dark = true) }
    var typed by remember(accent) { mutableStateOf(accent.takeIf { it != Theme.DYNAMIC_ACCENT }.orEmpty()) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label("Accent")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Swatch(dynamic, "Match wallpaper", accent == Theme.DYNAMIC_ACCENT, letter = "A") { onSelect(Theme.DYNAMIC_ACCENT) }
            ACCENTS.forEach { (hex, name) ->
                Swatch(Color(android.graphics.Color.parseColor(hex)), name, accent.equals(hex, ignoreCase = true)) { onSelect(hex) }
            }
        }
        OutlinedTextField(
            value = typed,
            onValueChange = { value ->
                typed = value.take(7)
                if (typed.matches(Regex("#[0-9A-Fa-f]{6}"))) onSelect(typed.uppercase())
            },
            label = { Text("Hex") },
            placeholder = { Text("#RRGGBB") },
            singleLine = true,
        )
    }
}

@Composable
private fun Swatch(color: Color, name: String, selected: Boolean, letter: String? = null, onSelect: () -> Unit) {
    val ring = if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent
    Box(
        Modifier.size(48.dp)
            .clip(CircleShape)
            .selectable(selected, role = Role.RadioButton, onClick = onSelect)
            .semantics { contentDescription = name }
            .padding(4.dp)
            .border(2.dp, ring, CircleShape)
            .padding(5.dp)
            .background(color, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        letter?.let { Text(it, color = Color.Black, style = MaterialTheme.typography.labelLarge) }
    }
}

@Composable
private fun Amount(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Label(label)
            Text("$value dp", style = MaterialTheme.typography.labelLarge)
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { if (it.roundToInt() != value) onChange(it.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}
