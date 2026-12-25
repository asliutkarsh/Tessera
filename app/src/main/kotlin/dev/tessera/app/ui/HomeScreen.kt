package dev.tessera.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tessera.app.R
import dev.tessera.core.ai.AiProvider

private val IDEAS = listOf(
    "Sleepy cat battery" to "A sleepy cat on a cushion that is more awake the fuller my battery is. It breathes, blinks and flicks its tail.",
    "City weather" to "The weather in Paris with the Eiffel Tower at the river, clouds and rain when it rains, and the next five days on little boats.",
    "Days until a trip" to "Days until my trip to Japan on 28 March, with a train passing Mount Fuji under falling cherry petals.",
    "Water tracker" to "A glass that fills with water each time I tap it, eight glasses a day, with waves and bubbles.",
    "Next meeting" to "My next meeting with a cosy desk at sunset, and how long I still have until it starts.",
    "Space clock" to "A clock with an astronaut floating slowly past planets and twinkling stars.",
)

@Composable
fun HomeScreen(model: MakerModel, sets: SetModel, onSet: () -> Unit, onStack: () -> Unit, onSettings: () -> Unit, onCommunity: () -> Unit) {
    val widgets by model.widgets.collectAsStateWithLifecycle()
    val saved = remember(widgets) { widgets.orEmpty().map { it.toGridItem() } }
    val shelf = rememberShelf(model.gallery)
    val state = rememberLazyGridState()
    Scaffold { padding ->
        WidgetGrid(
            // The header that stays at the top must not end up behind the clock of the phone.
            Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).consumeWindowInsets(padding).imePadding(),
            PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = padding.calculateBottomPadding() + 24.dp),
            state,
            isReady = widgets != null && shelf.items != null,
        ) {
            wide("maker") { Maker(model, onStack, onSettings) }
            wide("set") { SetEntry(sets, onSet) }
            model.work?.takeIf { it.subject.isNew }?.let { work -> wide("work") { WorkCard(model, work) } }
            widgets("Yours", saved) { model.open(Subject(id = it.id)) }
            wide("community") { PageRow("Community", "Widgets that other people made and published", onClick = onCommunity) }
            // It would jump down as soon as the others are there.
            if (widgets != null) shelf("Ready to use, or to change", shelf, state) { model.open(Subject(readyMade = it.readyMade)) }
        }
    }
}

@Composable
private fun Maker(model: MakerModel, onStack: () -> Unit, onSettings: () -> Unit) {
    val focus = LocalFocusManager.current
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Tessera", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = onStack) { Icon(painterResource(R.drawable.ic_layers), contentDescription = "Make a stack") }
            IconButton(onClick = onSettings) { Icon(painterResource(R.drawable.ic_settings), contentDescription = "Settings") }
        }
        Text(
            "What should your widget show?",
            style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() },
        )
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 2.dp) {
            Column(Modifier.padding(8.dp)) {
                PromptField({ model.request }, model::describe, "A cat that gets sleepier as my battery runs down", "Describe your widget", minLines = 3)
                val pick = rememberPicturePicker(model::addPicture)
                val picture = model.picture
                if (picture != null) PictureRow(model, picture, Modifier.padding(start = 12.dp, end = 4.dp))
                else TextButton(onClick = pick, contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Icon(painterResource(R.drawable.ic_picture), contentDescription = null)
                    Text("Make it look like a picture", Modifier.padding(start = 8.dp))
                }
                Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                        WidgetSize.entries.forEachIndexed { i, size ->
                            SegmentedButton(
                                selected = model.size == size,
                                onClick = { model.pick(size) },
                                shape = SegmentedButtonDefaults.itemShape(i, WidgetSize.entries.size),
                                icon = {},
                                label = { Text(size.title, maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                    SendButton("Create", enabled = (model.request.isNotBlank() || picture != null) && model.work == null) {
                        focus.clearFocus()
                        model.draw()
                    }
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IDEAS.forEach { (title, text) -> AssistChip(onClick = { model.describe(text) }, label = { Text(title) }, shape = CircleShape) }
        }
        model.notice?.let { NoticeText(it) }
        AiLine(model)
    }
}

/** Says which AI draws, and lets the user take another one. */
@Composable
fun AiLine(model: AiUser) {
    val ai by model.ai.collectAsStateWithLifecycle()
    val account = ai?.run { accounts.find { it.provider == selected } }
    if (ai == null) return
    TextButton(onClick = { model.chooseAi(true) }, contentPadding = PaddingValues(horizontal = 4.dp)) {
        Text(if (account == null) "Choose the AI that draws" else "Drawn by ${account.provider.shortTitle} · ${account.model}", maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

val AiProvider.shortTitle: String get() = title.substringBefore(" (")

@Composable
fun PromptField(text: () -> String, onChange: (String) -> Unit, placeholder: String, label: String, minLines: Int, modifier: Modifier = Modifier) {
    TextField(
        state = rememberTyped(text, onChange),
        placeholder = { Text(placeholder) },
        lineLimits = TextFieldLineLimits.MultiLine(minLines, 8),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent, disabledContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent,
        ),
        modifier = modifier.fillMaxWidth().semantics { contentDescription = label },
    )
}

@Composable
fun SendButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, shape = CircleShape, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(48.dp)) {
        Icon(painterResource(R.drawable.ic_send), contentDescription = label)
    }
}

/** A new widget that is still being drawn while the user looks at something else. */
@Composable
private fun WorkCard(model: MakerModel, work: MakerModel.Work) {
    val draft by model.draft.collectAsStateWithLifecycle()
    Column(
        Modifier.clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button) { model.open(work.subject) }.padding(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.fillMaxWidth(if (work.width < 250) 0.5f else 1f).heightIn(min = 80.dp)) { Canvas(draft, work.width, work.height, Modifier.fillMaxWidth()) }
        model.step?.let { StepLine(it) }
    }
}
