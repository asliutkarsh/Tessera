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
import androidx.compose.remote.player.view.RemoteComposePlayer
import dev.tessera.app.data.Contents
import dev.tessera.app.data.motionOf
import dev.tessera.app.graph
import dev.tessera.core.CounterSource
import dev.tessera.core.Counters
import dev.tessera.core.motion.Drawing
import dev.tessera.core.motion.Motion
import dev.tessera.core.motion.MotionPainter
import dev.tessera.core.motion.Tap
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
import java.time.LocalDate

/** Taps on a widget that is not saved, so that it can be tried out. Nothing of it is kept. */
class Trial {
    /** Counter to what was added, and whether that is after starting again from zero. */
    var changes by mutableStateOf(emptyMap<String, List<Double?>>())
        private set

    fun count(name: String, amount: Double?) {
        changes = changes + (name to changes[name].orEmpty() + amount)
    }

    internal fun on(motion: Motion, contents: Contents): Contents {
        if (changes.isEmpty()) return contents
        val today = LocalDate.now()
        return contents.copy(data = contents.data.mapValues { (name, data) ->
            val source = motion.sources[name] as? CounterSource
            val amounts = changes[name]
            if (source == null || amounts == null || data !is JsonObject) return@mapValues data
            val counts = Counters.entries(data, source.resets, today)
            val period = Counters.period(source.resets, today)
            Counters.data(source.goal, source.resets, counts + (period to amounts.fold(counts[period] ?: 0.0, Counters::apply)), today)
        })
    }
}

/**
 * A widget that moves as it will on the home screen, in the shape it was drawn for. [json] may be a drawing that is still
 * being written. Without [onTap] it is only something to look at.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@SuppressLint("RestrictedApi")
@Composable
fun LiveWidget(json: String, id: String?, modifier: Modifier = Modifier, enters: Boolean = false, trial: Trial? = null, onTap: ((Tap) -> Unit)? = null) {
    val graph = LocalContext.current.graph
    val wanted by rememberUpdatedState(json)
    var shown by remember(id) { mutableStateOf<Pair<Motion, Drawing>?>(null) }
    // Colours and the way of writing times come from there.
    val configuration = LocalConfiguration.current
    LaunchedEffect(id, trial, configuration) {
        var counts = emptyMap<String, Double>()
        var isFirst = enters
        snapshotFlow { wanted }.map { motionOf(it) }.filterNotNull()
            .flatMapLatest { motion ->
                combine(graph.store.contents(id, motion, samples = true), snapshotFlow { trial?.changes }) { contents, _ -> motion to (trial?.on(motion, contents) ?: contents) }
            }
            // While one is drawn there may be several newer ones, of which only the last matters.
            .conflate()
            .collect { (motion, contents) ->
                shown = withContext(Dispatchers.Default) {
                    val now = motion.sources.filterValues { it is CounterSource }.keys.mapNotNull { name -> contents.data[name].count?.let { name to it } }.toMap()
                    val before = counts.filter { (name, count) -> name in now && now[name] != count }
                    counts = now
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
                    .clickable(remember { MutableInteractionSource() }, ripple(), role = Role.Button) { onTap(area.tap) },
            )
        }
    }
}

private val JsonElement?.count: Double? get() = ((this as? JsonObject)?.get("value") as? JsonPrimitive)?.doubleOrNull
