package dev.tessera.core.ai

import dev.tessera.core.FeedSource
import dev.tessera.core.FetchResult
import dev.tessera.core.NetworkSource
import dev.tessera.core.RestSource
import dev.tessera.core.WeatherSource
import dev.tessera.core.motion.Motion
import dev.tessera.core.motion.MotionPainter
import dev.tessera.core.motion.Parsed
import dev.tessera.core.motion.Problem
import dev.tessera.core.motion.Stage
import dev.tessera.core.motion.TextRuler
import dev.tessera.core.motion.Unfinished
import dev.tessera.core.sampleData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * What the user wants. [current] is the drawing to change, or null for a new one. [picture] is a JPEG that it should look like, and
 * then the [request] may be empty. [family] is there for a widget of a set.
 */
class Order(val request: String, val width: Int, val height: Int, val current: String? = null, val picture: ByteArray? = null, val family: Family? = null)

sealed interface Written {
    data class Ready(val json: String) : Written
    data class Failed(val message: String, val link: String? = null) : Written
}

/** Has an animated widget drawn, tries it out, and has mistakes corrected. */
class MotionWriter(
    private val ai: AiClient,
    internal val fetch: suspend (NetworkSource) -> FetchResult,
    private val ruler: TextRuler,
    private val locale: () -> Locale = Locale::getDefault,
) {
    enum class Step { READING, THINKING, DRAWING, CHECKING, FIXING }

    /** [onDraft] gets what there is to see of the drawing while it is being written. It is called on a thread of the network. */
    suspend fun write(connection: AiConnection, order: Order, onStep: (Step) -> Unit = {}, onDraft: (String) -> Unit = {}): Written {
        onStep(Step.READING)
        // Some would take the request, leave the picture aside without a word, and charge for the drawing.
        if (order.picture != null && ai.canLook(connection) == false) return Written.Failed(CANNOT_LOOK_TEXT)
        val task = task(order, examples(order.request))
        val conversation = UUID.randomUUID().toString()
        var message = task
        var best: String? = null
        val answers = ConcurrentHashMap<NetworkSource, FetchResult>()
        repeat(1 + MAX_REPAIRS) { attempt ->
            onStep(if (attempt == 0) Step.THINKING else Step.FIXING)
            var shown = 0
            val answer = try {
                ai.ask(connection, GUIDE, message, conversation, order.picture) { text ->
                    // A correction would start with an empty canvas again, although there is already something to see.
                    if (attempt > 0) return@ask
                    val draft = Unfinished.close(text) ?: return@ask
                    if (draft.length == shown) return@ask
                    if (shown == 0) onStep(Step.DRAWING)
                    shown = draft.length
                    onDraft(draft)
                }
            } catch (e: AiException) {
                // Something that can be drawn is better than nothing, even with a small mistake in it.
                return best?.let(Written::Ready) ?: Written.Failed(e.message.orEmpty(), e.link)
            }
            onStep(Step.CHECKING)
            val json = find(answer)
            val checked = if (json == null) Checked(listOf(Problem("", "There was no JSON object in the answer")), false) else check(json, answers)
            if (json != null && checked.problems.isEmpty()) return Written.Ready(json)
            if (json != null && checked.isDrawable) best = json
            if (attempt == MAX_REPAIRS) return@repeat
            message = repair(task, json ?: answer, checked.problems)
        }
        return best?.let(Written::Ready)
            ?: Written.Failed("The model could not draw this. Describe it more simply, or pick a stronger model in the settings.")
    }

    internal class Checked(val problems: List<Problem>, val isDrawable: Boolean)

    /** Draws it with real data where that can be had now, and with examples of everything else. What was read stays in [answers]. */
    internal suspend fun check(json: String, answers: MutableMap<NetworkSource, FetchResult> = mutableMapOf()): Checked = withContext(Dispatchers.Default) {
        val motion = when (val parsed = Motion.parse(json)) {
            is Parsed.Wrong -> return@withContext Checked(parsed.problems, false)
            is Parsed.Right -> parsed.motion
        }
        val problems = mutableListOf<Problem>()
        val data = mutableMapOf<String, JsonElement>()
        coroutineScope {
            motion.sources.map { (name, source) ->
                async {
                    val result = if (source is NetworkSource) answers[source] ?: fetch(source).also { answers[source] = it } else null
                    Triple(name, source, result)
                }
            }.awaitAll()
        }.forEach { (name, source, result) ->
            val answer = (result as? FetchResult.Success)?.let { parseOrNull(it.body.decodeToString()) }
            (if (source is WeatherSource) source.sampleData else answer ?: source.sampleData)?.let { data[name] = it }
            if (result is FetchResult.Failure && !result.mayPass) {
                val advice = if (source is WeatherSource) "" else " Use an address that you are sure of, or draw the widget without it."
                problems += Problem("data.$name", result.message + "." + advice)
            }
        }
        val drawings = listOf(false, true).filter { isDark -> !isDark || motion.followsDark }.map { MotionPainter(motion, stage(motion, data, it)).paint() }
        val mistakes = drawings.flatMap { it.problems }
        problems += mistakes
        drawings.flatMapTo(LinkedHashSet()) { it.missing }.forEach { path ->
            val source = path.substringBefore('.').substringBefore('[')
            if (source !in data) return@forEach
            val shape = if (motion.sources[source] is RestSource || motion.sources[source] is FeedSource) " It sends: ${shorten(data.getValue(source), 1500)}" else ""
            problems += Problem("", "There is no $path in the data.$shape")
        }
        // A mistake inside a group leaves the rest of the group.
        val lost = mistakes.mapTo(HashSet()) { it.where.removeSuffix(".fill").removeSuffix(".stroke") }
        Checked(problems.distinct().take(MAX_PROBLEMS), motion.root["draw"].items.indices.any { "draw[$it]" !in lost })
    }

    private fun stage(motion: Motion, data: Map<String, JsonElement>, isDark: Boolean) =
        Stage(motion.width, motion.height, ZonedDateTime.now(), locale(), ruler, data, dark = isDark)

    /** What the addresses in a request send, so that nobody has to guess it. */
    private suspend fun examples(request: String): List<ApiExample> = coroutineScope {
        ADDRESS.findAll(request).map { it.value.trimEnd('.', ',', ')', '!', '?', ';', ':') }.distinct().take(MAX_ADDRESSES).toList().map { url ->
            async { (fetch(RestSource(url)) as? FetchResult.Success)?.let { ApiExample(url, it.body.decodeToString()) } }
        }.awaitAll().filterNotNull()
    }

    private fun task(order: Order, examples: List<ApiExample> = emptyList()): String = buildString {
        section("request", order.request.ifBlank { if (order.current == null) "Make a widget that looks like this picture." else "Make the widget look like this picture." })
        order.family?.let { family ->
            section("style_sheet", family.style)
            family.first?.let { section("first_widget", it) }
        }
        order.current?.let { section("current_widget", it) }
        examples.forEach { example ->
            val answer = parseOrNull(example.json)?.let { shorten(it, EXAMPLES_LENGTH / examples.size).toString() } ?: "Not JSON"
            section("api_example", "${example.url}\n$answer")
        }
        if (order.picture != null) append(PICTURE).append("\n\n")
        order.family?.let { append(it.rules).append("\n\n") }
        append("The size is ${order.width} x ${order.height}. ").append(circumstances(order.request)).append("\n\n")
        append(
            when {
                order.current == null -> "Design the widget. Answer with only the JSON."
                order.family != null -> "Draw the current widget again in the new style. It goes on showing the same things, with the same names in \"data\". Answer with only the complete JSON of the new drawing."
                order.picture != null -> "Change the current widget as the request says, with the look of the picture. It goes on showing the same things, with the same names in \"data\". Answer with only the complete JSON of the changed widget."
                else -> "Change the current widget as the request says, and keep everything else as it is, above all the names in \"data\". Answer with only the complete JSON of the changed widget."
            },
        )
    }

    /** What nobody writes into a request, but a drawing depends on. */
    internal fun circumstances(request: String): String {
        val today = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH).format(ZonedDateTime.now())
        val language = if (request.isBlank()) "in ${locale().getDisplayLanguage(Locale.ENGLISH)}" else "in the language of the request"
        return "Today is $today, in the time zone ${ZonedDateTime.now().zone.id}. Texts in the widget are $language."
    }

    private fun repair(task: String, answer: String, problems: List<Problem>): String = buildString {
        append(task).append("\n\n")
        section("previous_answer", answer)
        section("problems", problems.joinToString("\n") { "- $it" })
        append("Correct these problems and leave the rest as it is. Answer with only the complete JSON.")
    }

    /** The whole job as one text, to paste into any other AI app. A picture cannot be part of a text. */
    fun prompt(order: Order): String = (if (order.picture != null) ATTACH + "\n\n" else "") + GUIDE + "\n\n# Your task\n\n" + task(order)

    companion object {
        private const val MAX_REPAIRS = 2
        private const val MAX_PROBLEMS = 12
        private const val MAX_ADDRESSES = 3
        private const val EXAMPLES_LENGTH = 6_000
        private val ADDRESS = Regex("""https://[^\s"'<>]+""")

        private const val PICTURE = "The picture shows the look that is wanted. Study it first: how it is composed, its colours, its shapes and the thickness of its lines, " +
            "its kind of type, and its mood. Then draw all of that anew with your own shapes, as if the picture had been a widget from the start, and let it move. " +
            "If it is a screenshot with more on it, take the part that the request means, or else the widget that stands out most, and leave out everything around it, such as the icons and the bar at the top. " +
            "If it is a photo, turn it into a simple illustration with its light and its colours. Arrange it anew where the size has another shape. " +
            "The numbers, names and dates in it are examples of somebody else: show real data from your sources in their place, and leave out what no source has. " +
            "Do not copy logos, the faces of real people or long texts. Where the request says something else than the picture, the request is right."

        /** The first thing in the text, because a person has to do this. */
        private const val ATTACH = "Attach the picture to this message before you send it. If there is no picture here, ask for it and do not draw yet."

        internal val GUIDE by lazy {
            MotionWriter::class.java.getResource("/dev/tessera/core/motion/guide.md")!!.readText().trim()
        }

        /** Finds the drawing in an answer that may have words or code fences around it. */
        fun find(answer: String): String? = findObject(answer, key = "draw")
    }
}

/** A response that shows the model what an address sends. */
private class ApiExample(val url: String, val json: String)

/** `<\/` means the same as `</` in JSON, but cannot end a section early. */
internal fun StringBuilder.section(name: String, content: String) {
    append("<$name>\n").append(content.trim().replace("</", "<\\/")).append("\n</$name>\n\n")
}
