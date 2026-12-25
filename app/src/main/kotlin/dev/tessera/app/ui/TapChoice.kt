package dev.tessera.app.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tessera.app.widget.chosenTap
import dev.tessera.app.widget.isThere
import dev.tessera.core.AppsSource
import dev.tessera.core.CalendarSource
import dev.tessera.core.ContactsSource
import dev.tessera.core.HealthSource
import dev.tessera.core.MusicSource
import dev.tessera.core.PhotosSource
import dev.tessera.core.StepsSource
import dev.tessera.core.TimerSource
import dev.tessera.core.WeatherSource
import dev.tessera.core.motion.Motion
import dev.tessera.core.motion.Place
import dev.tessera.core.motion.Tap
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * What opens when the widget is tapped where the drawing has nothing of its own: what it opened so far, the app that goes
 * with what it shows, or any other. [answer] is what was picked before.
 */
@Composable
fun TapChoice(motion: Motion, answer: JsonElement?, onPick: (JsonElement) -> Unit) {
    // A count goes up when it is tapped, and would be of no use without that.
    if (motion.wholeTap?.let(UP_TO_YOU::matches) == false) return
    val context = LocalContext.current
    val usual = remember(motion) { usual(motion.wholeTap) }
    val fitting = remember(motion) { fitting(context, motion)?.takeIf { it.label != usual } }
    val chosen = chosenTap(answer)
    var isPicking by rememberSaveable { mutableStateOf(false) }
    val picked = if (chosen is Tap.App) summary(APP, answer) else null

    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionTitle("When you tap it")
            val choices = listOfNotNull(
                Triple(usual, chosen == null) { onPick(JsonNull) },
                fitting?.let { place -> Triple(place.label, chosen == Tap.Go(place)) { onPick(JsonPrimitive(place.name)) } },
                Triple(picked ?: "Other app", chosen is Tap.App) { isPicking = true },
            )
            // A long name takes two lines, and the others then become as tall.
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().height(IntrinsicSize.Max)) {
                choices.forEachIndexed { i, (label, isChosen, onClick) ->
                    SegmentedButton(
                        // Picking the same once more would change nothing, but make a copy of a widget that came with the app.
                        selected = isChosen, onClick = { if (!isChosen || i == choices.lastIndex) onClick() }, shape = SegmentedButtonDefaults.itemShape(i, choices.size),
                        modifier = Modifier.heightIn(min = 48.dp).fillMaxHeight(), icon = {},
                    ) { Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
    if (isPicking) AnswerDialog(APP, answer.takeIf { chosen is Tap.App }, onDismiss = { isPicking = false }) {
        isPicking = false
        onPick(it)
    }
}

private val APP = AppsSource("Which app?", count = 1)

/** Taps that only open or switch something. */
private val UP_TO_YOU = Regex("(open:|https://|refresh|torch|ringer|volume:|media:)[^{}]*")

/** What it opens as long as nothing is picked. */
private fun usual(words: String?): String = when {
    words == null -> "Tessera"
    words.startsWith("open:") -> Place.entries.find { it.name.equals(words.split(':')[1], ignoreCase = true) }?.label
    words.startsWith("https:") -> "Website"
    words == "refresh" -> "Refresh"
    else -> null
} ?: "As it was"

/** The place of the phone that goes with what a widget shows, if this phone has it. */
private fun fitting(context: Context, motion: Motion): Place? {
    val places = motion.sources.values.mapNotNull {
        when (it) {
            is WeatherSource -> Place.WEATHER
            is CalendarSource -> Place.CALENDAR
            MusicSource -> Place.MUSIC
            is StepsSource, is HealthSource -> Place.FITNESS
            is ContactsSource -> Place.CONTACTS
            is PhotosSource -> Place.GALLERY
            is TimerSource -> Place.ALARMS
            else -> null
        }
    }.ifEmpty { listOfNotNull(Place.ALARMS.takeIf { motion.sources.isEmpty() && CLOCK.containsMatchIn("${motion.root}") }) }
    return places.distinct().firstOrNull { isThere(context, it) }
}

private val CLOCK = Regex("""\b(hour|minute|clock|time)\b""")

private val Place.label: String
    get() = when (this) {
        Place.WEATHER -> "Weather app"
        Place.FITNESS -> "Fitness app"
        Place.MUSIC -> "Music app"
        Place.GALLERY -> "Photos"
        Place.ALARMS, Place.TIMER -> "Clock"
        else -> name.lowercase().replaceFirstChar(Char::uppercase)
    }
