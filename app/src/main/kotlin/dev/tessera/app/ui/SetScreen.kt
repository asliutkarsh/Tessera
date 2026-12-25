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
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tessera.app.data.motionOf
import dev.tessera.core.ai.Member
import dev.tessera.core.ai.Part
import dev.tessera.core.ai.WidgetSet

private val STYLES = listOf(
    "Misty mountains" to "Mountains cut from paper on a misty morning, soft colours, and a sun that rises between them.",
    "Little harbour" to "A small harbour in the evening with boats, lanterns and calm water, warm and a little sleepy.",
    "Quiet ink" to "Black ink on warm paper, one red dot, and a lot of empty space.",
    "Eighties sunset" to "A sunset over the sea in pink and orange with palm trees and thin glowing lines, like an album cover from the eighties.",
    "Cosy cats" to "Round cats in knitted jumpers, in cream, rust and forest green, always about to fall asleep.",
    "Space travel" to "A small rocket and friendly planets in deep blue, with stars that twinkle.",
)

private val CHANGES = listOf("Warmer colours", "Darker and calmer", "Bigger numbers", "Fewer details", "More movement")

/** The way in, which also shows how far the set is. */
@Composable
fun SetEntry(model: SetModel, onOpen: () -> Unit) {
    val set = model.set
    val done = set.members.count(set::isDone)
    PageRow(
        if (model.isBegun) set.name ?: "Your matching set" else "Make a matching set",
        when {
            model.isWorking -> "Being drawn. $done of ${set.members.size} widgets are ready"
            set.style == null -> "A clock, the weather and more in one style"
            set.missing.isEmpty() -> "Your set of ${set.members.size} widgets"
            else -> "$done of ${set.members.size} widgets are ready"
        },
        mark = if (model.isBegun) "Open" else "Start",
        onClick = onOpen,
    )
}

/** Several widgets that belong together: what they should look like, and then what became of them. */
@Composable
fun SetScreen(model: SetModel, asker: AccessAsker, onOpen: (String) -> Unit, onBack: () -> Unit) {
    if (model.isWorking) KeepScreenOn()
    if (model.isBegun) Result(model, asker, onOpen, onBack) else Form(model, onBack)
}

@Composable
private fun Form(model: SetModel, onBack: () -> Unit) = ScrollingPage("Matching set", onBack) {
    val set = model.set
    val focus = LocalFocusManager.current
    Text(
        "What should they look like?",
        style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.semantics { heading() },
    )
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 2.dp) {
        PromptField({ model.set.request }, model::describe, "A small harbour in the evening, warm and calm", "Describe the style", minLines = 3, modifier = Modifier.padding(8.dp))
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        STYLES.forEach { (title, text) -> AssistChip(onClick = { model.describe(text) }, label = { Text(title) }, shape = CircleShape) }
    }
    SectionTitle("Which widgets? Up to ${WidgetSet.MAX_MEMBERS}", Modifier.padding(top = 12.dp))
    Column {
        Part.entries.forEach { part ->
            PartRow(part, set.members.find { it.part == part }, canAdd = set.members.size < WidgetSet.MAX_MEMBERS, { model.toggle(part) }) { model.resize(part, it) }
        }
    }
    if (set.hasWeather) OutlinedTextField(
        state = rememberTyped({ model.set.place }, model::setPlace),
        label = { Text("City for the weather") },
        placeholder = { Text("Pune, India") },
        lineLimits = TextFieldLineLimits.SingleLine,
        modifier = Modifier.fillMaxWidth(),
    )
    model.notice?.let { NoticeText(it) }
    Button(
        onClick = { focus.clearFocus(); model.draw() },
        enabled = model.isDescribed && !model.isWorking,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 52.dp),
        shape = CircleShape,
    ) { Text(if (set.members.size > 1) "Make these ${set.members.size} widgets" else "Pick at least two") }
    if (set.members.size > 1) Cost(model, set.members.size + 1)
    AiLine(model)
}

@Composable
private fun PartRow(part: Part, member: Member?, canAdd: Boolean, onToggle: () -> Unit, onResize: (WidgetSize) -> Unit) {
    val isEnabled = member != null || canAdd
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).toggleable(member != null, enabled = isEnabled, role = Role.Checkbox) { onToggle() }.heightIn(min = 52.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = member != null, onCheckedChange = null, enabled = isEnabled)
            Text(part.title, color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isEnabled) 1f else 0.4f))
        }
        if (member != null) Box {
            var isOpen by remember { mutableStateOf(false) }
            val size = WidgetSize.entries.first { it.width == member.width && it.height == member.height }
            TextButton(onClick = { isOpen = true }, Modifier.semantics { contentDescription = "${part.title} size: ${size.title}" }) { Text(size.title) }
            DropdownMenu(isOpen, onDismissRequest = { isOpen = false }) {
                WidgetSize.entries.forEach { DropdownMenuItem(text = { Text(it.title) }, onClick = { isOpen = false; onResize(it) }) }
            }
        }
    }
}

/** People pay for every request, so this is said before the first one. */
@Composable
private fun Cost(model: SetModel, requests: Int) {
    val ai by model.ai.collectAsStateWithLifecycle()
    val provider = ai?.selected
    val count = if (requests == 1) "1 request" else "$requests requests"
    Hint(
        if (provider == null) "This takes $count to the AI, or only one if you copy it into another AI app yourself."
        else "This takes $count to ${provider.shortTitle}, and a few more if something has to be corrected.",
    )
}

@Composable
private fun Result(model: SetModel, asker: AccessAsker, onOpen: (String) -> Unit, onBack: () -> Unit) {
    val set = model.set
    val drawings by model.drawings.collectAsStateWithLifecycle()
    Page(set.name ?: "Matching set", onBack) { padding ->
        WidgetGrid(
            Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).consumeWindowInsets(padding).imePadding(),
            PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = padding.calculateBottomPadding() + 24.dp),
        ) {
            wide("state") { State(model) }
            items(set.members, { it.part.title }, span = { GridItemSpan(if (it.width < 250) 1 else maxLineSpan) }, contentType = { "member" }) { member ->
                MemberCard(model, member, member.id?.let(drawings::get), asker, onOpen)
            }
            if (!model.isWorking) wide("more") { More(model) }
        }
    }
}

@Composable
private fun State(model: SetModel) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Hint("“${model.set.request.trim()}”")
        if (model.isStyling) {
            val text = "Thinking up a style for all of them"
            Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = text })
        }
        if (model.isWorking) {
            Hint("You can leave this screen. What is ready is saved.")
            OutlinedButton(onClick = model::stop) { Text("Stop") }
        }
        model.notice?.let { NoticeText(it) }
    }
}

@Composable
private fun MemberCard(model: SetModel, member: Member, json: String?, asker: AccessAsker, onOpen: (String) -> Unit) {
    val work = model.works[member.part]
    val draft = work?.draft?.collectAsStateWithLifecycle()?.value
    val problem = model.problems[member.part]
    val id = member.id
    val motion = remember(json) { json?.let(::motionOf) }
    val name = motion?.name ?: member.part.title
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val card = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
        Box(if (id != null && work == null) card.clickable(role = Role.Button, onClickLabel = "Look at it and change it") { onOpen(id) } else card) {
            Canvas(draft ?: json, member.width, member.height, Modifier.fillMaxWidth(), id = id.takeIf { draft == null })
        }
        Text(name, Modifier.padding(horizontal = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        when {
            work != null -> Box(Modifier.padding(horizontal = 8.dp)) { work.step?.let { StepLine(it) } ?: Hint("Waits for its turn") }
            problem != null -> {
                NoticeText(problem)
                TextButton(onClick = { model.retry(member.part) }) { Text("Try again") }
            }
            !model.set.isDone(member) -> Hint(if (id != null) "Still in the old style" else if (model.isWorking) "Comes next" else "Not drawn yet", Modifier.padding(horizontal = 8.dp))
        }
        if (work == null && id != null && motion != null) {
            OutlinedButton(
                onClick = { asker.ask(motion.sources.values, explain = true) { model.addToHome(id) } },
                modifier = Modifier.semantics { contentDescription = "Add $name to the home screen" },
                contentPadding = PaddingValues(horizontal = 14.dp),
            ) { Text("Add to home screen", textAlign = TextAlign.Center) }
        }
    }
}

/** What can be done with the set once nothing is being drawn. */
@Composable
private fun More(model: SetModel) {
    val set = model.set
    val focus = LocalFocusManager.current
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val missing = set.missing.size
        if (missing > 0) {
            Button(onClick = model::draw, Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = CircleShape) { Text(if (missing == set.members.size) "Draw them" else "Draw the other $missing") }
            Cost(model, missing)
        }
        SectionTitle("Change all of them")
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 2.dp) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.Bottom) {
                PromptField({ model.change }, model::describeChange, "What should be different?", "Describe a change for all of them", minLines = 1, modifier = Modifier.weight(1f))
                SendButton("Change all of them", enabled = model.change.isNotBlank()) {
                    focus.clearFocus()
                    model.changeAll()
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CHANGES.forEach { change -> AssistChip(onClick = { model.describeChange(change) }, label = { Text(change) }, shape = CircleShape) }
        }
        if (model.change.isNotBlank()) Cost(model, set.members.size + 1)
        AiLine(model)
        PageRow("Make another set", "These widgets stay with your others", onClick = model::startOver)
    }
}
