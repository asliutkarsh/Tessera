package dev.tessera.core.community

import dev.tessera.core.CounterSource
import dev.tessera.core.Counters
import dev.tessera.core.RestSource
import dev.tessera.core.WeatherSource
import dev.tessera.core.motion.Motion
import dev.tessera.core.motion.MotionPainter
import dev.tessera.core.motion.Parsed
import dev.tessera.core.motion.Stage
import dev.tessera.core.motion.TextRuler
import dev.tessera.core.sampleData
import dev.tessera.core.share.SharedWidget
import dev.tessera.core.share.Unreadable
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.concurrent.thread

/** What was found in a drawing. Nothing with [mistakes] is published, and [notes] are for whoever looks at it. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
class Report(
    @EncodeDefault val mistakes: List<String> = emptyList(),
    @EncodeDefault val notes: List<String> = emptyList(),
    val name: String? = null,
    val width: Float? = null,
    val height: Float? = null,
)

/**
 * Looks at a drawing that somebody wants to publish: whether the app can read and draw it with examples, in several shapes and at
 * several hours, and whether it carries anything that others should not get.
 */
object Check {
    private val SKIES = listOf("clear", "partly", "cloudy", "fog", "drizzle", "rain", "snow", "storm")
    private val SHAPES = listOf(1f to 1f, 1f to 1.2f, 0.85f to 1f)
    private val HOURS = listOf(3, 10, 17, 23)
    private const val MAX_MESSAGES = 12

    /** About as wide as the letters of the phone. */
    private val RULER = TextRuler { text, size, _, _, _ -> text.length * size * 0.55f }

    fun report(text: String): Report {
        val motion = when (val parsed = Motion.parse(text)) {
            is Parsed.Right -> parsed.motion
            is Parsed.Wrong -> return Report(parsed.problems.map { "$it" }.short())
        }
        val (mistakes, notes) = drawn(motion)
        return Report((carried(text, motion) + mistakes).short(), notes.short(), motion.name, motion.width, motion.height)
    }

    /** Keys and names that whoever gets the widget could use, and taps that would tell a page something about them. */
    private fun carried(text: String, motion: Motion): List<String> {
        val headers = motion.sources.values.filterIsInstance<RestSource>().any { it.headers.isNotEmpty() }
        return listOfNotNull("A request has headers, which may hold a key. Take them out".takeIf { headers }) + when (val opened = SharedWidget.open(text)) {
            is SharedWidget -> opened.secrets.map { "The address at $it seems to carry a key or a name" }
            Unreadable.TELLS_TOO_MUCH -> listOf("A tap would pass on something from the phone to a web page")
            Unreadable.TOO_NEW, Unreadable.DAMAGED -> listOf("The app would not open it")
        }
    }

    private fun drawn(motion: Motion): Pair<List<String>, List<String>> {
        val examples = motion.sources.mapNotNull { (name, source) -> source.sampleData?.let { name to it } }.toMap()
        val unknown = motion.sources.keys - examples.keys
        val turned = motion.cards.indices.map { examples + (Motion.CARD to buildJsonObject { put("value", it) }) }.ifEmpty { listOf(examples) }
        val mistakes = turned.flatMap { data ->
            SHAPES.flatMap { shape -> HOURS.flatMap { hour -> problems(motion, data, hour, shape, unknown) } } + weathers(motion, data).flatMap { problems(motion, it, 13, unknown = unknown) }
        }
        val today = LocalDate.now()
        val nothing = motion.sources.mapNotNull { (name, source) -> (source as? CounterSource)?.let { name to Counters.data(it.goal, it.resets, emptyMap(), today) } }.toMap()
        val notes = unknown.map { "There is no example of what $it answers, so the pictures show dashes instead" } +
            problems(motion, nothing, 10, unknown = null).map { "Before there is any data: $it" }
        return mistakes to notes
    }

    /** With [unknown] null, nothing has to be there. */
    private fun problems(motion: Motion, data: Map<String, JsonElement>, hour: Int, shape: Pair<Float, Float> = 1f to 1f, unknown: Set<String>?): List<String> {
        val now = ZonedDateTime.now().withHour(hour)
        val drawing = MotionPainter(motion, Stage(motion.width * shape.first, motion.height * shape.second, now, Locale.UK, RULER, data)).paint()
        val missing = drawing.missing.filter { unknown != null && unknown.none { name -> it.substringBefore('.').substringBefore('[') == name.substringAfter('/') } }
        return drawing.problems.map { "$it" } + missing.map { "It asks for $it, which does not exist" }
    }

    private fun weathers(motion: Motion, data: Map<String, JsonElement>): List<Map<String, JsonElement>> {
        val weather = motion.sources.filterValues { it is WeatherSource }.keys.ifEmpty { return emptyList() }
        return SKIES.flatMap { sky ->
            listOf(0, 1).map { night ->
                data + weather.associateWith { name ->
                    val all = data.getValue(name).jsonObject
                    JsonObject(all + ("now" to JsonObject(all.getValue("now").jsonObject + mapOf("sky" to JsonPrimitive(sky), "night" to JsonPrimitive(night)))))
                }
            }
        }
    }

    private fun List<String>.short() = distinct().take(MAX_MESSAGES).map { it.take(200) }
}

/** `<drawing> <report>`: reads the first file and writes the second. */
fun main(args: Array<String>) {
    val (drawing, result) = args.map(::File)
    var report = Report(listOf("It takes too long to draw"))
    // It comes from a stranger, and may be made to run for ever or to use up all memory.
    val work = thread(isDaemon = true) {
        report = try {
            Check.report(drawing.readText())
        } catch (_: OutOfMemoryError) {
            Report(listOf("It takes too much memory to draw"))
        } catch (e: Throwable) {
            Report(listOf("It cannot be drawn: ${e.javaClass.simpleName}"))
        }
    }
    work.join(60_000)
    result.writeText(Json.encodeToString(Report.serializer(), report))
    Runtime.getRuntime().halt(0)
}
