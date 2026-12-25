package dev.tessera.core.motion

import dev.tessera.core.CounterReset
import dev.tessera.core.CounterSource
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

/**
 * An animated drawing that a widget can show. [root] is exactly what was written.
 * A stack has several of them in [cards]. Their sources are called `0/name`, `1/name` and so on, and [CARD] counts which one is on top.
 */
class Motion internal constructor(
    val root: JsonObject,
    val name: String,
    val width: Float,
    val height: Float,
    /** Seconds after which the movement may start again, for phones that can only play a few pictures in a circle. */
    val loop: Double,
    val sources: Map<String, Source>,
    val cards: List<Motion> = emptyList(),
) {
    /** Whether it looks different in dark mode, and so has to be drawn for both. */
    val followsDark: Boolean by lazy { DARK.containsMatchIn(root.toString()) }

    /** What a tap on the whole widget does, in the words of the drawing. Null if it says nothing about that. */
    val wholeTap: String? by lazy {
        (root["taps"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.firstOrNull { "area" !in it }
            ?.get("do")?.let { (it as? JsonPrimitive)?.content ?: "$it" }
    }

    companion object {
        const val CARD = "card"
        const val MAX_CARDS = 8
        private val DARK = Regex("""\bdark\b""")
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
            return if ("stack" in root) stack(root) else parse(root)
        }

        /** The cards are drawings of their own. The first one says what shape the stack has, unless the stack does. */
        private fun stack(root: JsonObject): Parsed {
            val cards = (root["stack"] as? JsonArray).orEmpty()
            if (cards.size !in 1..MAX_CARDS) return Parsed.Wrong(listOf(Problem("stack", "Expected a list of 1 to $MAX_CARDS drawings")))
            val read = cards.mapIndexed { i, card ->
                when (val parsed = if (card is JsonObject && "stack" !in card) parse(card) else Parsed.Wrong(listOf(Problem("", "Expected a drawing")))) {
                    is Parsed.Right -> parsed.motion
                    is Parsed.Wrong -> return Parsed.Wrong(parsed.problems.map { Problem(listOf("stack[$i]", it.where).filter(String::isNotEmpty).joinToString("."), it.message) })
                }
            }
            val (width, height) = if ("size" in root) size(root) ?: return Parsed.Wrong(listOf(NO_SIZE)) else listOf(read[0].width, read[0].height)
            val sources = read.flatMapIndexed { i, card -> card.sources.map { (name, source) -> "$i/$name" to source } }.toMap()
            return Parsed.Right(
                Motion(root, name(root) ?: "Stack", width, height, read.maxOf(Motion::loop), sources + (CARD to CounterSource(resets = CounterReset.NEVER, sample = 0.0)), read),
            )
        }

        private val NO_SIZE = Problem("size", "Expected [width, height], such as [360, 170]")

        private fun size(root: JsonObject): List<Float>? = (root["size"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull?.toFloat() }
            ?.takeIf { size -> size.size == 2 && size.all { it in 40f..2000f } }

        private fun name(root: JsonObject): String? = (root["name"] as? JsonPrimitive)?.contentOrNull?.trim()?.take(60)?.ifEmpty { null }

        private fun parse(root: JsonObject): Parsed {
            fun wrong(where: String, message: String) = Parsed.Wrong(listOf(Problem(where, message)))
            val size = size(root) ?: return Parsed.Wrong(listOf(NO_SIZE))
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
                    name = name(root) ?: "Widget",
                    width = size[0],
                    height = size[1],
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

/** A picture as it is in a file, such as a JPEG or PNG. The lengths are in pixels. */
class Picture(val bytes: ByteArray, val width: Int, val height: Int)

fun interface Pictures {
    /** The picture at [address], cut to a shape of [width] by [height] dp. Where it can be coloured in, it is with [tint]. */
    fun find(address: String, width: Float, height: Float, tint: Int?): Picture?
}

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
    val pictures: Pictures = Pictures { _, _, _, _ -> null },
) {
    internal fun copy(data: Map<String, JsonElement>, before: Map<String, Double>) =
        Stage(width, height, now, locale, ruler, data, corner, hours24, dark, palette, before, entering, still, clocksApart, pictures)
}

/** A finished drawing. [taps] are not part of it, because the player of Android 16 cannot start anything by itself. */
class Drawing(
    val bytes: ByteArray,
    val taps: List<TapArea>,
    val problems: List<Problem>,
    /** Parts of the data that were asked for and are not there, such as `w.now.temperature`. */
    val missing: Set<String>,
    val clocks: List<ClockText> = emptyList(),
    /** Whether the wallpaper can be seen around or through it. */
    val isSeeThrough: Boolean = false,
    /** How many bytes of it are photos and icons. */
    val pictureBytes: Int = 0,
    /** Whether parts are left out because the player could not remember them all. */
    val isCut: Boolean = false,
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
    /** Set for one that counts seconds instead of showing the time of day. */
    val ticker: Ticker? = null,
) {
    enum class Anchor { START, MIDDLE, END }
}

/** Counts the seconds from [since], or until then if it goes [down]. In milliseconds since 1970. */
data class Ticker(val since: Long, val down: Boolean)
