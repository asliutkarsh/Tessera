package dev.tessera.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.DateTimeException
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * What the person filled in or set going for an [OwnSource]. What is stored is
 * for `text` and `date` a text, for `list` `[{ text, done }]`, for `photos` a list of addresses,
 * for `apps` `[{ name, app }]`, for `contacts` `[{ name, number }]` and for `timer` `{ since, before, rounds }`.
 */
object Own {
    const val MAX_TEXT = 600
    const val MAX_LINES = 30
    const val MAX_ITEMS = 12

    /** What a drawing sees of it. Null as long as there is no answer. */
    fun data(source: OwnSource, stored: JsonElement?, now: ZonedDateTime): JsonObject? = when (source) {
        is TextSource -> text(stored)?.let { buildJsonObject { put("value", it) } }
        is ListSource -> lines(stored).takeIf { it.isNotEmpty() }?.let { lines ->
            buildJsonObject {
                put("items", JsonArray(lines.map { line -> buildJsonObject { put("text", line.text); put("done", line.done) } }))
                put("count", lines.size)
                put("done", lines.count(Line::done))
                put("left", lines.count { !it.done })
            }
        }
        is DateSource -> text(stored)?.let(::day)?.let { date(it, now.toLocalDate()) }
        is PhotosSource -> items(stored, source.count).ifEmpty { null }?.let { list(it) }
        is AppsSource -> items(stored, source.count).mapNotNull { it as? JsonObject }.ifEmpty { null }?.let { apps ->
            list(
                apps.map { app ->
                    buildJsonObject {
                        put("name", app["name"] ?: JsonPrimitive(""))
                        val id = (app["app"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                        put("icon", "icon:$id")
                        put("glyph", "glyph:$id")
                    }
                },
            )
        }
        is ContactsSource -> items(stored, source.count).mapNotNull { it as? JsonObject }.ifEmpty { null }?.let { people ->
            list(
                people.map { person ->
                    val name = (person["name"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
                    buildJsonObject {
                        put("name", name)
                        put("first", name.substringBefore(' '))
                        put("initials", initials(name))
                    }
                },
            )
        }
        is TimerSource -> timer(source, stored, now)
    }

    /** An example answer, for a widget that has not been filled in yet. */
    fun sample(source: OwnSource, today: LocalDate): JsonElement = when (source) {
        is TextSource -> JsonPrimitive(source.sample ?: "Something to remember")
        is ListSource -> write(source.sample.ifEmpty { listOf("Water the plants", "Call the dentist", "Buy oranges", "Finish the book") }.mapIndexed { i, text -> Line(text, i == 0) })
        is DateSource -> JsonPrimitive(source.sample?.takeIf { day(it) != null } ?: today.plusDays(47).toString())
        is PhotosSource -> JsonArray(List(source.count.coerceIn(1, MAX_ITEMS)) { JsonPrimitive("sample:photo${it % SAMPLE_PHOTOS + 1}") })
        is AppsSource -> JsonArray(List(source.count.coerceIn(1, MAX_ITEMS)) { i ->
            buildJsonObject { put("name", SAMPLE_APPS[i % SAMPLE_APPS.size]); put("app", "sample:${SAMPLE_APPS[i % SAMPLE_APPS.size].lowercase()}") }
        })
        is ContactsSource -> JsonArray(List(source.count.coerceIn(1, MAX_ITEMS)) { i ->
            buildJsonObject { put("name", SAMPLE_PEOPLE[i % SAMPLE_PEOPLE.size]); put("number", "") }
        })
        // A good third of it has gone by, and it is running.
        is TimerSource -> buildJsonObject { put("since", System.currentTimeMillis() - ((source.seconds ?: 780.0) * 420).toLong()); put("before", 0); put("rounds", 2) }
    }

    /** One line of a `list`. */
    data class Line(val text: String, val done: Boolean = false)

    fun lines(stored: JsonElement?): List<Line> = (stored as? JsonArray).orEmpty().take(MAX_LINES).mapNotNull { line ->
        val text = ((line as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
        text?.let { Line(it, ((line as JsonObject)["done"] as? JsonPrimitive)?.booleanOrNull == true) }
    }

    fun write(lines: List<Line>): JsonArray = buildJsonArray {
        lines.filter { it.text.isNotBlank() }.take(MAX_LINES).forEach { line -> add(buildJsonObject { put("text", line.text.trim().take(MAX_TEXT)); put("done", line.done) }) }
    }

    /** Ticks a line off, or takes the tick away again. */
    fun tick(stored: JsonElement?, index: Int): JsonArray = write(lines(stored).mapIndexed { i, line -> if (i == index) line.copy(done = !line.done) else line })

    /** What to do with a timer. */
    enum class TimerChange { START, STOP, TOGGLE, RESET }

    fun change(source: TimerSource, stored: JsonElement?, change: TimerChange, now: Long): JsonObject {
        val state = state(stored)
        val passed = passed(source, state, now)
        val isOver = source.seconds.let { it != null && passed >= it }
        val isRunning = state.since != null && !isOver
        val rounds = state.rounds + if (isOver) 1 else 0
        val next = when {
            change == TimerChange.RESET -> State(null, 0.0, 0)
            change == TimerChange.STOP || change == TimerChange.TOGGLE && isRunning -> if (isOver) State(null, 0.0, rounds) else State(null, passed, state.rounds)
            isRunning -> state
            // One that has run out starts all over again.
            else -> State(now, if (isOver) 0.0 else passed, rounds)
        }
        return buildJsonObject { put("since", next.since); put("before", next.before); put("rounds", next.rounds) }
    }

    /** When a timer that is running has run out, in milliseconds. Null for one that stands still or counts up. */
    fun end(source: TimerSource, stored: JsonElement?): Long? {
        val state = state(stored)
        return state.since?.plus(((source.seconds ?: return null) - state.before).times(1000).toLong())
    }

    /** [before] is how many seconds had passed when it was last started. */
    private class State(val since: Long?, val before: Double, val rounds: Int)

    private fun state(stored: JsonElement?): State {
        val json = stored as? JsonObject ?: JsonObject(emptyMap())
        fun number(key: String) = json[key] as? JsonPrimitive
        return State(number("since")?.longOrNull, number("before")?.doubleOrNull ?: 0.0, number("rounds")?.doubleOrNull?.toInt() ?: 0)
    }

    private fun passed(source: TimerSource, state: State, now: Long): Double =
        (state.before + if (state.since == null) 0.0 else (now - state.since) / 1000.0).coerceIn(0.0, source.seconds ?: Double.MAX_VALUE)

    private fun timer(source: TimerSource, stored: JsonElement?, now: ZonedDateTime): JsonObject {
        val time = now.toInstant().toEpochMilli()
        val state = state(stored)
        val passed = passed(source, state, time)
        val total = source.seconds
        val isOver = total != null && passed >= total
        val isRunning = state.since != null && !isOver
        return buildJsonObject {
            put("running", isRunning)
            put("passed", passed)
            put("total", total ?: 0.0)
            put("left", if (total == null) 0.0 else total - passed)
            // A clock that started then and never stopped would show the same.
            if (isRunning) put("start", state.since!! - (state.before * 1000).toLong())
            if (isRunning && total != null) put("end", end(source, stored))
            put("done", isOver)
            put("rounds", state.rounds + if (isOver) 1 else 0)
        }
    }

    /** [day] itself, how far away it is, and when it comes round again, as a birthday does. */
    private fun date(day: LocalDate, today: LocalDate): JsonObject = buildJsonObject {
        put("value", day.toString())
        put("days", ChronoUnit.DAYS.between(today, day))
        // 29 February is kept on the 28th in other years.
        val next = generateSequence(0L) { it + 1 }.map { day.plusYears((today.year - day.year).toLong() + it) }.first { it >= today }
        put("next", next.toString())
        put("nextDays", ChronoUnit.DAYS.between(today, next))
        put("years", ChronoUnit.YEARS.between(day, today).coerceAtLeast(0))
    }

    fun day(text: String): LocalDate? = try {
        LocalDate.parse(text.trim().take(10)).takeIf { it.year in 1900..2200 }
    } catch (_: DateTimeException) {
        null
    }

    fun initials(name: String): String = name.split(' ').filter { it.isNotEmpty() && it[0].isLetterOrDigit() }
        .let { parts -> listOfNotNull(parts.firstOrNull(), parts.drop(1).lastOrNull()) }.joinToString("") { it.take(1) }.uppercase().ifEmpty { "?" }

    private fun text(stored: JsonElement?): String? = (stored as? JsonPrimitive)?.takeIf { it != JsonNull }?.contentOrNull?.trim()?.take(MAX_TEXT)?.ifEmpty { null }

    private fun items(stored: JsonElement?, count: Int): List<JsonElement> = (stored as? JsonArray).orEmpty().take(count.coerceIn(1, MAX_ITEMS))

    private fun list(items: List<JsonElement>) = buildJsonObject {
        put("items", JsonArray(items))
        put("count", items.size)
    }

    const val SAMPLE_PHOTOS = 6
    val SAMPLE_APPS = listOf("Phone", "Messages", "Camera", "Music", "Maps", "Mail", "Calendar", "Browser", "Photos", "Notes", "Clock", "Shop")
    private val SAMPLE_PEOPLE = listOf("Maya Rao", "Sam Lee", "Mum", "Noah Kim", "Zoe Ortiz", "Dad", "Ines Costa", "Omar Aziz", "Lena Berg", "Ravi Shah", "Emma Hill", "Leo Marin")
}
