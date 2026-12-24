package dev.tessera.core.motion

import dev.tessera.core.Source
import dev.tessera.core.isNestedTooDeep
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.time.ZonedDateTime
import java.util.Locale

/** Something wrong with a drawing. [where] is the way to it, such as `draw[2].fill`. */
data class Problem(val where: String, val message: String) {
    override fun toString() = if (where.isEmpty()) message else "$where: $message"
}

/** What happens when part of the widget is tapped. */
sealed interface Tap {
    data class Add(val counter: String, val amount: Double) : Tap
    data class Reset(val counter: String) : Tap
    data class Open(val url: String) : Tap
    data object Refresh : Tap
}

/** An animated drawing that a widget can show. [root] is exactly what was written. */
class Motion internal constructor(
    val root: JsonObject,
    val name: String,
    val width: Float,
    val height: Float,
    /** Seconds after which the movement may start again, for phones that can only play a few pictures in a circle. */
    val loop: Double,
    val sources: Map<String, Source>,
) {
    companion object {
        const val MAX_LENGTH = 200_000
        @OptIn(ExperimentalSerializationApi::class)
        private val lenient = Json { ignoreUnknownKeys = true; isLenient = true; allowTrailingComma = true; allowComments = true }

        fun parse(text: String): Parsed {
            fun wrong(where: String, message: String) = Parsed.Wrong(listOf(Problem(where, message)))
            if (text.length > MAX_LENGTH) return wrong("", "This is too long for a widget")
            if (isNestedTooDeep(text)) return wrong("", "There are too many groups inside groups")
            val root = try {
                lenient.parseToJsonElement(text) as? JsonObject ?: return wrong("", "This is not a JSON object")
            } catch (e: SerializationException) {
                return wrong("", "This is not valid JSON: ${e.message?.lineSequence()?.first()}")
            }
            val size = (root["size"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull } ?: emptyList()
            if (size.size != 2 || size.any { it !in 40.0..2000.0 }) return wrong("size", "Expected [width, height], such as [360, 170]")
            val problems = mutableListOf<Problem>()
            val sources = when (val data = root["data"]) {
                null -> emptyMap()
                is JsonObject -> data.mapNotNull { (name, value) ->
                    try {
                        name to source(value)
                    } catch (e: IllegalArgumentException) {
                        problems += Problem("data.$name", e.message?.lineSequence()?.first() ?: "There is a mistake in this source")
                        null
                    }
                }.toMap()
                else -> return wrong("data", "Expected an object with a name for each source")
            }
            if (problems.isNotEmpty()) return Parsed.Wrong(problems)
            return Parsed.Right(
                Motion(
                    root = root,
                    name = (root["name"] as? JsonPrimitive)?.contentOrNull?.trim()?.take(60)?.ifEmpty { null } ?: "Widget",
                    width = size[0].toFloat(),
                    height = size[1].toFloat(),
                    loop = (root["loop"] as? JsonPrimitive)?.doubleOrNull?.coerceIn(1.0, 20.0) ?: 4.0,
                    sources = sources,
                ),
            )
        }

        private fun source(json: JsonElement): Source {
            if (json !is JsonObject) throw IllegalArgumentException("Expected an object with a \"type\"")
            return lenient.decodeFromJsonElement(Source.serializer(), json)
        }
    }
}

sealed interface Parsed {
    class Right(val motion: Motion) : Parsed
    class Wrong(val problems: List<Problem>) : Parsed
}

/** How wide a text is, in the same unit as [size]. */
fun interface TextRuler {
    fun width(text: String, size: Float, weight: Int, font: Font, italic: Boolean): Float
}

/** The numbers are those of the player. */
enum class Font(val number: Int) { DEFAULT(0), SANS(1), SERIF(2), MONO(3) }

/** Where and when a [Motion] is drawn. */
class Stage(
    /** The size of the widget, in dp. */
    val width: Float,
    val height: Float,
    val now: ZonedDateTime,
    val locale: Locale,
    val ruler: TextRuler,
    val data: Map<String, JsonElement> = emptyMap(),
    /** How round the corners of a widget are on this phone, in dp. */
    val corner: Float = 24f,
    val hours24: Boolean = true,
    val dark: Boolean = false,
    /** Colours from the wallpaper, by name. */
    val palette: Map<String, Int> = emptyMap(),
    /** What counters stood at before the tap that is drawn now, so that they can move to their new value. */
    val before: Map<String, Double> = emptyMap(),
    /** Whether things may come in, which they should not do again at every tap. */
    val entering: Boolean = true,
    /** Set to draw a picture that stands still, as it is after this many seconds. */
    val still: Double? = null,
    /** Whether to leave clocks out and list them in [Drawing.clocks], for a phone that shows them on top of pictures. */
    val clocksApart: Boolean = false,
)

/** A finished drawing. [taps] are not part of it, because the player of Android 16 cannot start anything by itself. */
class Drawing(
    val bytes: ByteArray,
    val taps: List<TapArea>,
    val problems: List<Problem>,
    /** Parts of the data that were asked for and are not there, such as `w.now.temperature`. */
    val missing: Set<String>,
    val clocks: List<ClockText> = emptyList(),
)

/** A clock that is not part of the drawing. All lengths are in dp of the widget, and [pattern] is one of Android's TextClock. */
data class ClockText(
    val pattern: String,
    val x: Float,
    val baseline: Float,
    val anchor: Anchor,
    val size: Float,
    val weight: Int,
    val font: Font,
    val color: Int,
) {
    enum class Anchor { START, MIDDLE, END }
}

/** The edges are fractions of the width and height of the widget. */
data class TapArea(val left: Float, val top: Float, val right: Float, val bottom: Float, val tap: Tap, val label: String)
