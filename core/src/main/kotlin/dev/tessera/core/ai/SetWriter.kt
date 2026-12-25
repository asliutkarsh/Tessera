package dev.tessera.core.ai

import dev.tessera.core.FetchResult
import dev.tessera.core.WeatherSource
import dev.tessera.core.motion.Motion
import dev.tessera.core.motion.Parsed
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.util.UUID

/** What a widget of a set goes by: the [style] sheet, the [first] one that is finished, and [rules] about both. */
class Family internal constructor(internal val style: String, internal val first: String?, internal val rules: String)

/**
 * Has several widgets drawn that belong together. A style sheet comes first, then one widget after it, and then the others after both.
 * Each of them is drawn and corrected like a single one.
 */
class SetWriter(private val ai: AiClient, private val writer: MotionWriter) {
    /** Providers count how many requests come at the same time. */
    private val gate = Semaphore(2)

    /** Says why there is no weather for the set, before anything is paid for. */
    suspend fun problem(set: WidgetSet): String? =
        if (set.hasWeather) (writer.fetch(WeatherSource(set.place.trim())) as? FetchResult.Failure)?.message else null

    /** The sheet for a new set, or a new sheet once something was said about the last one. */
    suspend fun style(connection: AiConnection, set: WidgetSet): Written {
        val task = buildString {
            sections(set)
            append("The person wants ").append(list(set)).append(" ${writer.circumstances(set.request)}\n\n")
            append("Do not draw them yet. First write the style sheet that all of them will follow. ").append(SHEET)
            if (set.style != null) append("\n\n").append(NEW_SHEET)
            append("\n\nAnswer with only the JSON of the style sheet.")
        }
        val conversation = UUID.randomUUID().toString()
        var message = task
        var best: String? = null
        repeat(2) {
            val answer = try {
                ai.ask(connection, MotionWriter.GUIDE, message, conversation)
            } catch (e: AiException) {
                return best?.let(Written::Ready) ?: Written.Failed(e.message.orEmpty(), e.link)
            }
            val sheet = findObjects(answer, ::isSheet).firstOrNull()?.let(::parseOrNull) as? JsonObject
            val problems = if (sheet == null) listOf("There was no JSON object with \"let\" in the answer") else mistakes(sheet)
            if (sheet != null) best = sheet.toString()
            if (best != null && problems.isEmpty()) return Written.Ready(best)
            message = buildString {
                append(task).append("\n\n")
                section("previous_answer", sheet?.toString() ?: answer)
                section("problems", problems.joinToString("\n") { "- $it" })
                append("Correct these problems and leave the rest as it is. Answer with only the complete JSON of the style sheet.")
            }
        }
        return best?.let(Written::Ready)
            ?: Written.Failed("The model could not think of a style. Describe it in other words, or pick a stronger model in the settings.")
    }

    /**
     * Draws a [member] of a set that has a style sheet. [first] is the finished widget that it has to match, or null if it is the first
     * itself. [current] is what it looks like now, if there is something to replace. It waits until it is its turn.
     */
    suspend fun draw(
        connection: AiConnection, set: WidgetSet, member: Member, first: String?, current: String?,
        onStep: (MotionWriter.Step) -> Unit = {}, onDraft: (String) -> Unit = {},
    ): Written = gate.withPermit {
        val rules = buildString {
            append("This widget is one of ").append(list(set)).append(" Draw only this one: ${set.brief(member)}.\n\n").append(FOLLOW)
            if (first != null) append("\n\n").append(MATCH)
        }
        val order = Order(set.words, member.width, member.height, current, family = Family(set.style!!, first, rules))
        writer.write(connection, order, onStep, onDraft)
    }

    /**
     * The job of drawing these [members] as one text, to paste into any other AI app. It begins with a new sheet if there is none that
     * they could follow, or if it [restyles] the set. [drawings] is what there is already.
     */
    fun prompt(set: WidgetSet, members: List<Member>, restyles: Boolean, drawings: Map<Part, String>): String = buildString {
        append(MotionWriter.GUIDE).append("\n\n# Your task\n\n")
        val needsSheet = set.style == null || restyles
        sections(set)
        val first = if (needsSheet) null else set.members.firstOrNull { set.isDone(it) && it !in members }?.let { drawings[it.part] }
        first?.let { section("first_widget", it) }
        members.forEach { member -> drawings[member.part]?.let { section("current_${member.part.name.lowercase()}", it) } }
        append("The person wants ").append(list(set)).append(" This time you answer with several drawings instead of one. ${writer.circumstances(set.request)}\n\n")
        if (needsSheet) {
            append("First write the style sheet that all of them follow. ").append(SHEET)
            if (set.style != null) append("\n\n").append(NEW_SHEET)
            append("\n\nThen draw each widget after it. ")
        }
        append(FOLLOW).append("\n\n").append(if (first != null) MATCH else TOGETHER).append("\n\n")
        append("These are the widgets to draw, each as a complete drawing with its own \"name\", \"size\" and \"let\":\n")
        members.forEach { append("- ${it.width} x ${it.height}: ${set.brief(it)}.\n") }
        if (members.any { it.part in drawings }) append("\nWhat there is of them now is above. They go on showing the same things, with the same names in \"data\".\n")
        append("\nAnswer with only one JSON object: { ")
        if (needsSheet) append("\"style\": the style sheet, ")
        append("\"widgets\": [ the drawings, in this order ] }")
    }

    private fun StringBuilder.sections(set: WidgetSet) {
        section("request", set.words)
        set.style?.let { section("style_sheet", it) }
    }

    /** Tries the sheet out, because a mistake in it would be in every widget, and would have to be paid for each time. */
    private suspend fun mistakes(sheet: JsonObject): List<String> {
        val colours = (sheet["let"] as JsonObject).filterValues { '#' in it.string.orEmpty() }.keys.toList()
        val trial = buildJsonObject {
            putJsonArray("size") { add(170); add(170) }
            put("let", sheet.getValue("let"))
            sheet["background"]?.let { put("background", it) }
            putJsonArray("draw") {
                addJsonObject {
                    put("type", "group")
                    putJsonArray("translate") { add(85); add(85) }
                    put("draw", sheet["motif"] ?: JsonPrimitive("missing"))
                }
                colours.forEach { name ->
                    addJsonObject {
                        put("type", "circle")
                        put("cx", 85)
                        put("cy", 85)
                        put("r", 1)
                        put("fill", "{$name}")
                    }
                }
            }
        }
        return writer.check(trial.toString()).problems.map { problem ->
            val swatch = SWATCH.matchEntire(problem.where)?.groupValues?.get(1)?.toInt()
            when {
                swatch != null -> "let.${colours[swatch - 1]}: ${problem.message}"
                else -> problem.toString().replace("draw[0].draw[", "motif[").replace(Regex("^draw\\[0]"), "motif")
            }
        }.distinct()
    }

    /** What an answer from another AI app has in it. */
    class Answer(val style: String?, val drawings: Map<Part, String>)

    companion object {
        private val SWATCH = Regex("""draw\[([1-9]\d*)](\.fill)?""")

        private fun isSheet(json: JsonElement?) = json.at("let") is JsonObject && json.at("draw") == null

        /** Finds the widgets in an answer, also when some of them are missing or broken. Their data shows which is which. */
        fun find(answer: String, members: List<Member>): Answer {
            val left = findObjects(answer) { it.at("draw") != null && it.at("size") != null }
                .mapNotNull { json -> (Motion.parse(json) as? Parsed.Right)?.let { json to it.motion.sources.values } }.toMutableList()
            val drawings = mutableMapOf<Part, String>()
            members.sortedBy { it.part.reads == null }.forEach { (part) ->
                val match = left.firstOrNull { (_, sources) -> part.reads == null || sources.any(part.reads) } ?: return@forEach
                left -= match
                drawings[part] = match.first
            }
            return Answer(findObjects(answer, ::isSheet).firstOrNull()?.let(::parseOrNull)?.toString(), drawings)
        }

        /** The style in the words of the person, with what was said about it since. */
        private val WidgetSet.words: String
            get() = if (changes.isEmpty()) request else request.trim() + "\n\nWhat was said about it later, where the last counts most:\n" + changes.joinToString("\n") { "- $it" }

        private fun WidgetSet.brief(member: Member) =
            member.part.brief.replace("WEATHER_SOURCE", """{ "type": "weather", "place": ${JsonPrimitive(place.trim())} }""")

        private fun list(set: WidgetSet) =
            "${set.members.size} widgets that lie next to each other on one home screen: ${set.members.joinToString { "${it.part.title.lowercase()} (${it.width} x ${it.height})" }}."

        private const val SHEET = """Whoever draws a widget sees only this sheet and one finished widget, so write down everything that makes them belong together, and nothing that is only for one of them. Put the style of the request into something you can see: a world, a material or a way of drawing that has room for the time, the sky, a level and a list alike.

It is one JSON object of this shape. The words in it are only an example:

```
{
  "name": "Harbour",
  "idea": "Everything is cut from thick paper and lies in layers over a calm sea at dusk.",
  "let": {
    "paper": "dark ? '#16232E' : '#F6E9D7'",
    "deep": "dark ? '#0F1922' : '#EED7BC'",
    "ink": "dark ? '#F6E9D7' : '#1E3442'",
    "quiet": "dark ? '#A9B8BF' : '#5B6B72'",
    "accent": "dark ? '#F2875C' : '#D9572B'",
    "second": "dark ? '#4F8C93' : '#2F6F78'"
  },
  "background": { "linear": ["left", "top", "left", "bottom"], "colors": ["{paper}", "{deep}"] },
  "motif": [ { "type": "path", "d": "M-22 6 L22 6 L14 16 L-14 16 Z", "fill": "{accent}" }, { "type": "path", "d": "M-2 2 L-2 -24 L16 2 Z", "fill": "{ink}" } ],
  "shapes": "Flat layers with one soft edge. Corners of 14, circles where something counts. No outlines.",
  "lines": "3 wide with round ends, only in quiet.",
  "type": "Sans. The main number is 64 high with weight 800 in ink, a title 17 with weight 700 in ink, everything else 12 with weight 600 in quiet. Capitals only at the start.",
  "composition": "The main number stands at the lower left, 22 from the edges. The scene lies behind it at the right and runs off the edge. A third stays empty.",
  "movement": "Layers drift sideways by 3 to 5 units, one swing in 6 seconds, each a little later than the one before. The motif rocks by 4 degrees. Loop 6."
}
```

- "let" is the palette: five to seven colours under short names that say what they are for, each with a value for the day and one for the night as in the example. If the style lives from being dark or from being light, both values may be the same. "ink" is for text and has to be very easy to read on "paper" and on "deep", and "quiet" still easy, by day and by night. Two of them are strong colours that everybody would recognise the set by.
- "background" is the same for every widget and uses those names. Tie gradients to left, top, right and bottom, so that they fit any size. Leave it out only if the widgets are to have shapes of their own.
- "motif" is a list of 1 to 8 shapes around 0,0, about 50 units large, in those colours. It comes back in every widget, larger, smaller or as a part of the scene, so choose something that can.
- The rest is said in a few short sentences each, with numbers wherever there are any. The sizes of type are for a widget of 170 x 170."""

        private const val NEW_SHEET = "The style sheet above is what they follow now. Write it anew so that it does what was said last, clearly enough that everybody sees the difference, and keep whatever has nothing to do with that."

        private const val FOLLOW = "Follow the style sheet closely. Copy its \"let\" as it is, and add names of your own after it if you need some. Copy its \"background\" as it is. Take every colour from those names, as in \"fill\": \"{accent}\", and with two more digits where something should be see-through: \"{ink}40\". " +
            "Draw the motif from the same shapes, somewhere in the picture where it has a meaning. Keep to its numbers for corners, lines, type and movement. The main number stays clear of the scene, also when it gets as long as it can, such as 100 or -12°. The \"name\" is the name of the style and a word for what the widget shows."

        private const val MATCH = "The first widget is finished, and is there for you to match. Whoever sees both side by side has to know at once that one hand made them: the same margins, sizes of type, thickness of lines, amount of detail and calm. What yours shows is different, so it needs a picture of its own from the same world. Do not repeat the scene of the first one."

        private const val TOGETHER = "Whoever sees them side by side has to know at once that one hand made them: the same margins, sizes of type, thickness of lines, amount of detail and calm. Each has a picture of its own from the same world, and none repeats the scene of another."
    }
}
