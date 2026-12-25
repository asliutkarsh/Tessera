package dev.tessera.app.ui

import android.annotation.SuppressLint
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ripple
import androidx.compose.remote.player.view.RemoteComposePlayer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import dev.tessera.app.data.Contents
import dev.tessera.app.data.motionOf
import dev.tessera.app.graph
import dev.tessera.core.CounterSource
import dev.tessera.core.Counters
import dev.tessera.core.ListSource
import dev.tessera.core.Own
import dev.tessera.core.OwnSource
import dev.tessera.core.TimerSource
import dev.tessera.core.motion.Drawing
import dev.tessera.core.motion.Motion
import dev.tessera.core.motion.MotionPainter
import dev.tessera.core.motion.Tap
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** Taps on a widget that is not saved, so that it can be tried out. Nothing of it is kept. */
class Trial {
    /** What was done so far to each counter and list, in that order. */
    private var changes by mutableStateOf(emptyMap<String, List<Tap>>())
    private var timers by mutableStateOf(emptyMap<String, JsonElement>())

    /** Changes with every tap. */
    internal val state get() = changes to timers

    fun act(motion: Motion, taps: List<Tap>) = taps.forEach { tap ->
        fun change(name: String, change: Tap = tap) { changes = changes + (name to changes[name].orEmpty() + change) }
        when (tap) {
            is Tap.Add -> change(tap.counter)
            is Tap.Set -> change(tap.counter)
            is Tap.Reset -> change(tap.counter)
            is Tap.Roll -> change(tap.counter, Tap.Set(tap.counter, Random.nextInt(1, tap.sides + 1).toDouble()))
            is Tap.Tick -> change(tap.list)
            is Tap.Timer -> (motion.sources[tap.timer] as? TimerSource)?.let { source ->
                val before = timers[tap.timer] ?: Own.sample(source, LocalDate.now())
                timers = timers + (tap.timer to Own.change(source, before, tap.change, System.currentTimeMillis()))
            }
            is Tap.Switch, is Tap.Opens, Tap.Refresh -> {}
        }
    }

    internal fun on(motion: Motion, contents: Contents): Contents {
        val today = LocalDate.now()
        return contents.copy(data = contents.data.mapValues { (name, data) ->
            val taps = changes[name].orEmpty()
            when (val source = motion.sources[name]) {
                is CounterSource -> if (taps.isEmpty() || data !is JsonObject) data else {
                    val counts = Counters.entries(data, source.resets, today)
                    val period = Counters.period(source.resets, today)
                    val count = taps.fold(counts[period] ?: 0.0) { count, tap ->
                        when (tap) {
                            is Tap.Add -> Counters.apply(count, tap.amount)
                            is Tap.Set -> tap.value
                            else -> 0.0
                        }
                    }
                    Counters.data(source.goal, source.resets, counts + (period to count), today)
                }
                is ListSource -> {
                    val lines = taps.fold((data as? JsonObject)?.get("items")) { lines, tap -> Own.tick(lines, (tap as Tap.Tick).index) }
                    Own.data(source, lines, ZonedDateTime.now()) ?: data
                }
                is TimerSource -> timers[name]?.let { Own.data(source, it, ZonedDateTime.now()) } ?: data
                else -> data
            }
        })
    }
}

/**
 * A widget that moves as it will on the home screen, in the shape it was drawn for. [json] may be a drawing that is still
 * being written. Without [onTap] it is only something to look at. One that [isForeign] was made by somebody else and is not
 * kept yet, so it gets nothing that this phone knows.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@SuppressLint("RestrictedApi")
@Composable
fun LiveWidget(json: String, id: String?, modifier: Modifier = Modifier, enters: Boolean = false, trial: Trial? = null, isForeign: Boolean = false, onTap: ((List<Tap>) -> Unit)? = null) {
    val graph = LocalContext.current.graph
    val wanted by rememberUpdatedState(json)
    var shown by remember(id) { mutableStateOf<Pair<Motion, Drawing>?>(null) }
    // Colours and the way of writing times come from there.
    val configuration = LocalConfiguration.current
    LaunchedEffect(id, trial, configuration) {
        var shownData = emptyMap<String, JsonElement>()
        var isFirst = enters
        snapshotFlow { wanted }.map { motionOf(it) }.filterNotNull()
            .flatMapLatest { motion ->
                val contents = if (isForeign) graph.store.examples(motion) else graph.store.contents(id, motion, samples = true)
                combine(contents, snapshotFlow { trial?.state }) { contents, _ -> motion to (trial?.on(motion, contents) ?: contents) }
            }
            // While one is drawn there may be several newer ones, of which only the last matters.
            .conflate()
            .collect { (motion, contents) ->
                shown = withContext(Dispatchers.Default) {
                    // What somebody can change, so that it moves from what it was.
                    val now = motion.sources.filterValues { it is CounterSource || it is OwnSource }.keys.mapNotNull { name -> contents.data[name]?.let { name to it.still } }.toMap()
                    val before = shownData.filter { (name, data) -> name in now && now[name] != data }.mapValues { (_, data) -> data.count ?: 0.0 }
                    shownData = now
                    motion to MotionPainter(motion, graph.stages.stage(motion.width, motion.height, contents.data, before, entering = isFirst)).paint()
                }
                isFirst = false
            }
    }

    val (motion, drawing) = shown ?: return Box(modifier)
    BoxWithConstraints(modifier.aspectRatio(motion.width / motion.height)) {
        AndroidView(
            factory = { RemoteComposePlayer(it) },
            update = { player ->
                if (player.tag !== drawing) {
                    player.tag = drawing
                    player.setDocument(drawing.bytes)
                }
            },
            // The player would describe every single word in the picture.
            modifier = Modifier.fillMaxSize().clearAndSetSemantics { contentDescription = motion.name },
        )
        if (onTap != null) drawing.taps.forEach { area ->
            Box(
                Modifier.offset(maxWidth * area.left, maxHeight * area.top)
                    .size(maxWidth * (area.right - area.left), maxHeight * (area.bottom - area.top))
                    .semantics { contentDescription = area.label }
                    .clickable(remember { MutableInteractionSource() }, ripple(), role = Role.Button) { onTap(area.taps) },
            )
        }
    }
}

/** Without what time alone changes. */
private val JsonElement.still: JsonElement get() = if (this is JsonObject && "running" in this) JsonObject(this - "passed" - "left") else this

private val JsonElement?.count: Double? get() = ((this as? JsonObject)?.get("value") as? JsonPrimitive)?.doubleOrNull
