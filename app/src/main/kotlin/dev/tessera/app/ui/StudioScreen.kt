package dev.tessera.app.ui

import android.net.Uri
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tessera.app.R
import dev.tessera.app.data.Access
import dev.tessera.app.data.AddOn
import dev.tessera.app.data.MusicReader
import dev.tessera.app.data.motionOf
import dev.tessera.app.graph
import dev.tessera.app.ui.settings.ConfirmDialog
import dev.tessera.app.widget.LockScreen
import dev.tessera.app.widget.TAPPED
import dev.tessera.app.widget.open
import dev.tessera.app.widget.source
import dev.tessera.core.AskedSource
import dev.tessera.core.FeedSource
import dev.tessera.core.MusicSource
import dev.tessera.core.RestSource
import dev.tessera.core.WeatherSource
import dev.tessera.core.ai.MotionWriter
import dev.tessera.core.motion.Motion
import dev.tessera.core.motion.Tap
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

private val CHANGES = listOf("Make it night time", "Softer colours", "Bigger numbers", "Slower and calmer", "More life in the background")

/** One widget: how it moves, what should be different, and the way to the home screen. */
@Composable
fun StudioScreen(model: MakerModel, asker: AccessAsker, onBack: () -> Unit) {
    val subject = model.subject ?: return
    val saved by model.drawing.collectAsStateWithLifecycle()
    val draft by model.draft.collectAsStateWithLifecycle()
    val canUndo by model.canUndo.collectAsStateWithLifecycle()
    val isWorking = model.isWorkingHere
    // The old drawing stays until there is something of the new one.
    val json = draft.takeIf { isWorking } ?: saved
    val motion = remember(saved) { saved?.let(::motionOf) }
    var isDeleting by rememberSaveable { mutableStateOf(false) }
    var isSharing by rememberSaveable(subject.id) { mutableStateOf(false) }
    // The source that is being filled in.
    var asked by rememberSaveable(subject.id) { mutableStateOf<String?>(null) }
    val answers by model.answers.collectAsStateWithLifecycle()

    if (isWorking) KeepScreenOn()
    Page(
        title = if (subject.isNew) "New widget" else motion?.name.orEmpty(),
        onBack = onBack,
        actions = {
            if (canUndo && !isWorking) IconButton(onClick = model::undo) { Icon(painterResource(R.drawable.ic_undo), contentDescription = "Undo the last change") }
            if (motion != null && subject.shared == null && !isWorking) IconButton(onClick = { isSharing = true }) { Icon(painterResource(R.drawable.ic_share), contentDescription = "Share") }
            if (subject.id != null && !isWorking) IconButton(onClick = { isDeleting = true }) { Icon(painterResource(R.drawable.ic_delete), contentDescription = "Delete") }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().consumeWindowInsets(padding).imePadding().verticalScroll(rememberScrollState())
                .padding(padding).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val work = model.work.takeIf { isWorking }
            val width = work?.width ?: motion?.width?.toInt() ?: model.size.width
            val height = work?.height ?: motion?.height?.toInt() ?: model.size.height
            Wallpaper {
                val trial = remember(subject) { Trial() }
                val context = LocalContext.current
                val scope = rememberCoroutineScope()
                val onTap = { taps: List<Tap> ->
                    val opens = taps.singleOrNull() as? Tap.Opens
                    val id = subject.id
                    if (opens?.source != null && subject.shared != null) model.notice = Notice("Keep the widget first. Then you can fill in what belongs here.")
                    else if (opens != null) scope.launch {
                        // What it shows may only be an example, and then the app or person has to be picked first.
                        if (id == null && opens.source != null || !open(context, id.orEmpty(), opens)) asked = opens.source
                    } else {
                        val list = taps.firstNotNullOfOrNull { (it as? Tap.Tick)?.list }
                        if (list != null && id != null && list !in answers) asked = list
                        if (id == null && motion != null) trial.act(motion, taps)
                        model.act(taps)
                    }
                    Unit
                }
                Canvas(
                    json, width, height, Modifier.widthIn(max = width.dp).fillMaxWidth(),
                    id = subject.id, enters = !isWorking, trial = trial.takeIf { subject.id == null }, isForeign = subject.shared != null, onTap = onTap.takeIf { !isWorking },
                )
            }
            if (isWorking) {
                model.step?.let { StepLine(it) }
                if (work != null) Hint(if (work.order.request.isEmpty()) "Like your picture" else "“${work.order.request}”")
                OutlinedButton(onClick = model::stop, Modifier.align(Alignment.CenterHorizontally)) { Text("Stop") }
                return@Column
            }
            model.notice?.let { NoticeText(it) }
            if (subject.isNew) {
                Button(onClick = model::draw, enabled = model.hasRequest && model.work == null) { Text("Try again") }
                AiLine(model)
                return@Column
            }
            if (motion != null) {
                if (subject.shared != null) ReceivedWidget(model, subject.shared, saved!!, motion, asker)
                else Ready(model, motion, asker, answers, onAsk = { asked = it })
            }
        }
    }
    asked?.let { name ->
        val source = motion?.sources?.get(name) as? AskedSource ?: return@let
        AnswerDialog(source, answers[name], onDismiss = { asked = null }) { asked = null; model.answer(name, it) }
    }
    if (isSharing) saved?.let { ShareSheet(it, canPublish = subject.id != null) { isSharing = false } }
    if (isDeleting) {
        ConfirmDialog(
            title = "Delete this widget?",
            text = "Where it is on your home screen, it asks for another one.",
            action = "Delete",
            onConfirm = model::delete,
            onDismiss = { isDeleting = false },
        )
    }
}

@Composable
private fun Ready(model: MakerModel, motion: Motion, asker: AccessAsker, answers: Map<String, JsonElement>, onAsk: (String) -> Unit) {
    val context = LocalContext.current
    val sources = motion.sources.values
    // Reading the version makes this look again after an answer.
    val missing = asker.version.let { Access.missing(context, sources) }
    val addOn = asker.version.let { if (MusicSource in sources) MusicReader.addOn(context) else AddOn.ON }
    Button(
        onClick = { asker.ask(sources, explain = true) { model.addToHome() } },
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = CircleShape,
    ) { Text("Add to home screen") }
    val asked = motion.sources.mapNotNull { (name, source) -> (source as? AskedSource)?.let { name to it } }
    if (asked.isNotEmpty()) Column {
        asked.forEach { (name, source) ->
            val answer = summary(source, answers[name])
            PageRow(source.question, answer ?: "What you see is an example", mark = if (answer == null) "Fill in" else "Change") { onAsk(name) }
        }
    }
    TapChoice(motion, answers[TAPPED]) { model.answer(TAPPED, it) }
    AccessHint(sources, missing) { asker.ask(sources, explain = false, insist = true) }
    if (addOn != AddOn.ON) AddOnNote(addOn)
    if (missing.none(Access::isEssential) && addOn == AddOn.ON) Errors(model, motion)
    if (LockScreen.isOffered(context)) LockScreenSteps()
    sources.filterIsInstance<WeatherSource>().firstOrNull()?.let { Place(it.place, model::setPlace) }
    // The AI may have chosen the address, so it should be plain to see.
    val hosts = sources.mapNotNull { source -> ((source as? RestSource)?.url ?: (source as? FeedSource)?.url)?.let { Uri.parse(it).host } }.distinct()
    if (hosts.isNotEmpty()) Hint("Reads its numbers from ${hosts.joinToString(" and ")}")

    val focus = LocalFocusManager.current
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 2.dp) {
        Column(Modifier.padding(8.dp)) {
            val pick = rememberPicturePicker(model::addPicture)
            model.picture?.let { PictureRow(model, it, Modifier.padding(start = 8.dp, top = 8.dp)) }
            Row(verticalAlignment = Alignment.Bottom) {
                PromptField({ model.change }, model::describeChange, "What should be different?", "Describe a change", minLines = 1, modifier = Modifier.weight(1f))
                if (!model.hasPicture) IconButton(onClick = pick) { Icon(painterResource(R.drawable.ic_picture), contentDescription = "Make it look like a picture") }
                SendButton("Change", enabled = model.hasRequest && model.work == null) {
                    focus.clearFocus()
                    model.draw()
                }
            }
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CHANGES.forEach { change -> AssistChip(onClick = { model.describeChange(change) }, label = { Text(change) }, shape = CircleShape) }
    }
    if (model.work != null) Hint("Another widget is being drawn. This one can be changed after that.") else AiLine(model)
}

/** What went wrong the last time the data was read. */
@Composable
private fun Errors(model: MakerModel, motion: Motion) {
    val store = LocalContext.current.graph.store
    val id = model.subject?.id
    val contents by remember(id, motion) { store.contents(id, motion) }.collectAsStateWithLifecycle(null)
    val errors = contents?.errors?.values?.distinct().orEmpty()
    if (errors.isEmpty()) return
    errors.forEach { NoticeText(Notice(it, isError = true), isAnswer = false) }
    TextButton(onClick = { model.refresh(force = true) }) { Text("Try again") }
}

@Composable
private fun Place(place: String, onChange: (String) -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Weather for $place", Modifier.weight(1f))
        TextButton(onClick = { asking = true }) { Text("Change place") }
    }
    if (asking) {
        val city = rememberTextFieldState()
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Which place?") },
            text = {
                OutlinedTextField(city, label = { Text("City") }, placeholder = { Text("Pune, India") }, lineLimits = TextFieldLineLimits.SingleLine)
            },
            confirmButton = {
                TextButton(onClick = { asking = false; onChange(city.text.toString()) }, enabled = city.text.isNotBlank()) { Text("Change") }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
        )
    }
}

/** Something like a home screen behind the widget. */
@Composable
private fun Wallpaper(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) listOf(Color(0xFF1E2438), Color(0xFF2B2440), Color(0xFF3A2A3C))
    else listOf(Color(0xFFCFDcF5), Color(0xFFE4D9EC), Color(0xFFF5E2D6))
    Box(
        Modifier.fillMaxWidth().background(Brush.linearGradient(colors), RoundedCornerShape(32.dp)).padding(horizontal = 14.dp, vertical = 32.dp),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** The widget, or a gently glowing empty one until there is something to see. */
@Composable
fun Canvas(
    json: String?, width: Int, height: Int, modifier: Modifier,
    id: String? = null, enters: Boolean = false, trial: Trial? = null, isForeign: Boolean = false, onTap: ((List<Tap>) -> Unit)? = null,
) {
    if (json != null) return LiveWidget(json, id, modifier.aspectRatio(width.toFloat() / height), enters, trial, isForeign, onTap)
    val glow by rememberInfiniteTransition(label = "glow").animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Reverse), label = "glow")
    val from = MaterialTheme.colorScheme.tertiary
    Box(
        modifier.aspectRatio(width.toFloat() / height).background(
            Brush.linearGradient(
                listOf(from.copy(alpha = 0.18f), Color(0xFFFFB38A).copy(alpha = 0.45f), from.copy(alpha = 0.18f)),
                start = Offset(-600f + 1600f * glow, 0f), end = Offset(200f + 1600f * glow, 500f),
            ),
            RoundedCornerShape(24.dp),
        ),
    )
}

@Composable
fun StepLine(step: MotionWriter.Step) {
    val text = when (step) {
        MotionWriter.Step.READING -> "Reading your description"
        MotionWriter.Step.THINKING -> "Thinking up a design"
        MotionWriter.Step.DRAWING -> "Drawing"
        MotionWriter.Step.CHECKING -> "Trying it out"
        MotionWriter.Step.FIXING -> "Correcting small mistakes"
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleMedium)
        LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = text })
    }
}

@Composable
fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}
