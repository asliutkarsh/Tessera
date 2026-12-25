package dev.tessera.app.data

import androidx.room.withTransaction
import dev.tessera.core.CalendarSource
import dev.tessera.core.CounterReset
import dev.tessera.core.CounterSource
import dev.tessera.core.Counters
import dev.tessera.core.DeviceSource
import dev.tessera.core.FetchResult
import dev.tessera.core.HealthSource
import dev.tessera.core.HeartSource
import dev.tessera.core.ListSource
import dev.tessera.core.MIN_REFRESH_MINUTES
import dev.tessera.core.MusicSource
import dev.tessera.core.NetworkSource
import dev.tessera.core.Own
import dev.tessera.core.OwnSource
import dev.tessera.core.RefreshPlanner
import dev.tessera.core.SleepSource
import dev.tessera.core.Source
import dev.tessera.core.StepReading
import dev.tessera.core.Steps
import dev.tessera.core.StepsSource
import dev.tessera.core.TimerSource
import dev.tessera.core.WeatherSource
import dev.tessera.core.WorkoutsSource
import dev.tessera.core.cacheKey
import dev.tessera.core.motion.Motion
import dev.tessera.core.motion.Parsed
import dev.tessera.core.motion.Tap
import dev.tessera.core.sampleData
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** What there is to show in a drawing. */
data class Contents(
    val data: Map<String, JsonElement>,
    /** Source name to what went wrong the last time it was read. */
    val errors: Map<String, String> = emptyMap(),
)

/** What the steps are counted under. Not the name of a counter, so no widget can add to them. */
internal const val STEPS = "@steps"

/** The widgets, where they are placed, and the data that they show. */
class WidgetStore(
    private val db: TesseraDatabase,
    private val fetch: suspend (NetworkSource) -> FetchResult,
    private val readDevice: () -> JsonObject,
    private val readCalendar: (days: Int, now: ZonedDateTime) -> JsonObject,
    private val readSteps: suspend () -> StepReading?,
    private val readMusic: suspend () -> JsonObject,
    private val readHealth: suspend (HealthSource) -> JsonObject?,
    private val isOnline: () -> Boolean,
    private val now: () -> ZonedDateTime = ZonedDateTime::now,
) {
    private enum class Outcome { DONE, FAILED }

    /** Two readings stored in the wrong order would look like a restart of the phone. */
    private val stepsLock = Mutex()

    /** A tap and the add-on may both ask, and the older answer must not come last. */
    private val musicLock = Mutex()

    val widgets: Flow<List<SavedWidget>> = db.widgets().observeAll()

    fun observe(id: String): Flow<SavedWidget?> = db.widgets().observe(id).distinctUntilChanged()

    fun canUndo(id: String): Flow<Boolean> = db.widgets().countVersions(id).map { it > 0 }.distinctUntilChanged()

    suspend fun get(id: String): SavedWidget? = db.widgets().get(id)

    /** Saves a new widget and returns its id. */
    suspend fun add(json: String): String = UUID.randomUUID().toString().also { db.widgets().upsert(saved(it, json)) }

    /** Everything it has counted stays, as long as the counter keeps its name. */
    suspend fun change(id: String, json: String) = db.widgets().change(saved(id, json))

    suspend fun undo(id: String) = db.widgets().undo(id) { saved(id, it) }

    suspend fun delete(id: String) = db.widgets().delete(id)

    private fun saved(id: String, json: String): SavedWidget {
        val motion = requireNotNull(motionOf(json)) { "Only drawings can be saved" }
        return SavedWidget(id, motion.name, json, now().toInstant().toEpochMilli())
    }

    suspend fun place(appWidgetId: Int, widgetId: String) = db.placed().upsert(Placed(appWidgetId, widgetId))

    suspend fun placed(appWidgetId: Int): SavedWidget? = db.placed().get(appWidgetId)?.let { get(it.widgetId) }

    /** The places on the home screen where a widget is, or where any is. */
    suspend fun places(widgetId: String? = null): List<Int> =
        db.placed().all().filter { widgetId == null || it.widgetId == widgetId }.map { it.appWidgetId }

    suspend fun removePlaces(appWidgetIds: List<Int>) = db.placed().delete(appWidgetIds)

    /** The sources of everything on the home screen. */
    suspend fun placedSources(): List<Source> = db.widgets().placed().flatMap { motionOf(it.json)?.sources?.values.orEmpty() }

    /** The widgets on the home screen with such a source. */
    suspend fun placed(has: (Source) -> Boolean): List<String> =
        db.widgets().placed().filter { saved -> motionOf(saved.json)?.sources?.values.orEmpty().any(has) }.map { it.id }

    /** Whether anything on the home screen draws hands of a clock, a countdown or the like. */
    suspend fun showsTime(): Boolean = db.widgets().placed().any { TIME.containsMatchIn(it.json) }

    /** What a widget shows that somebody else made, before it is kept: nothing of what is known here. */
    fun examples(motion: Motion): Flow<Contents> = flowOf(Contents(motion.sources.mapNotNull { (name, source) -> source.sampleData?.let { name to it } }.toMap(), emptyMap()))

    /**
     * What the widget with this [id] shows, as it is stored now. With [samples], whatever is not there yet is made up.
     * So are the counters when there is no [id], because empty ones say little about how a widget will look.
     */
    fun contents(id: String?, motion: Motion, samples: Boolean = false): Flow<Contents> {
        val keys = motion.sources.mapNotNull { (name, source) -> source.key?.let { name to it } }.toMap()
        val counters = motion.sources.mapNotNull { (name, source) -> countId(id, name, source)?.let { name to it } }.toMap()
        val asked = motion.sources.filterValues { it is OwnSource && id != null }.keys.associateWith { "$id/$it" }
        return combine(responses(keys.values), counts(counters.values), answers(asked.values)) { responses, counts, answers ->
            val today = now().toLocalDate()
            val rows = keys.mapNotNull { (name, key) -> responses[key]?.let { name to it } }.toMap()
            val data = motion.sources.mapNotNull { (name, source) ->
                val count = counts[counters[name]]
                val known = when (source) {
                    is CounterSource -> if (samples && id == null) null else Counters.data(source.goal, source.resets, count.orEmpty(), today)
                    is StepsSource -> if (rows[name]?.body == null) null else Counters.data(source.goal, CounterReset.DAILY, count.orEmpty(), today)
                    is SleepSource -> rows[name]?.body?.let { withGoal(it, source.goal) }
                    is WorkoutsSource -> rows[name]?.body?.let { withGoal(it, source.goal) }
                    is OwnSource -> if (id == null) null else Own.data(source, answers[asked[name]], now())
                    else -> rows[name]?.body?.let(Json::parseToJsonElement)
                }
                (known ?: if (samples) source.sampleData else null)?.let { name to it }
            }.toMap()
            Contents(data, rows.mapNotNull { (name, row) -> row.error?.let { name to it } }.toMap())
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    private fun responses(keys: Collection<String>): Flow<Map<String, CachedResponse>> =
        if (keys.isEmpty()) flowOf(emptyMap())
        else db.responses().observe(keys.distinct()).distinctUntilChanged().map { rows -> rows.associateBy { it.key } }

    private fun counts(ids: Collection<String>): Flow<Map<String, Map<LocalDate, Double>>> =
        if (ids.isEmpty()) flowOf(emptyMap())
        else db.counts().observe(ids.distinct()).distinctUntilChanged().map { rows ->
            rows.groupBy { it.id }.mapValues { (_, counts) -> counts.associate { LocalDate.parse(it.period) to it.count } }
        }

    private fun answers(ids: Collection<String>): Flow<Map<String, JsonElement>> =
        if (ids.isEmpty()) flowOf(emptyMap())
        else db.answers().observe(ids.toList()).distinctUntilChanged().map { rows -> rows.associate { it.id to Json.parseToJsonElement(it.body) } }

    /** Does what [taps] change in the widget itself. Returns the names of what has changed, with what a counter stood at before. */
    suspend fun act(widgetId: String, taps: List<Tap>): Map<String, Double> {
        val sources = get(widgetId)?.let { motionOf(it.json) }?.sources ?: return emptyMap()
        val before = mutableMapOf<String, Double>()
        suspend fun count(name: String, by: (Double) -> Double) {
            val source = sources[name] as? CounterSource ?: return
            val current = change(countId(widgetId, name, source)!!, Counters.period(source.resets, now().toLocalDate()), by)
            before.putIfAbsent(name, current)
        }
        suspend fun answer(name: String, by: (JsonElement?) -> JsonElement) {
            db.answers().upsert(StoredAnswer("$widgetId/$name", by(answer(widgetId, name)).toString()))
            before.putIfAbsent(name, 0.0)
        }
        // One transaction, so that quick taps are all counted.
        db.withTransaction {
            taps.forEach { tap ->
                when (tap) {
                    is Tap.Add -> count(tap.counter) { Counters.apply(it, tap.amount) }
                    is Tap.Set -> count(tap.counter) { tap.value.coerceAtLeast(0.0) }
                    is Tap.Roll -> count(tap.counter) { Random.nextInt(1, tap.sides + 1).toDouble() }
                    is Tap.Reset -> count(tap.counter) { 0.0 }
                    is Tap.Tick -> if (sources[tap.list] is ListSource && answer(widgetId, tap.list) != null) answer(tap.list) { Own.tick(it, tap.index) }
                    is Tap.Timer -> (sources[tap.timer] as? TimerSource)?.let { source ->
                        answer(tap.timer) { Own.change(source, it, tap.change, now().toInstant().toEpochMilli()) }
                    }
                    is Tap.Switch, is Tap.Opens, Tap.Refresh -> {}
                }
            }
        }
        return before
    }

    /** What is stored for a source that asks, or for a timer. */
    suspend fun answer(widgetId: String, name: String): JsonElement? = db.answers().get("$widgetId/$name")?.let(Json::parseToJsonElement)

    /** The same for all of them, by the name of the source. */
    fun observeAnswers(widgetId: String): Flow<Map<String, JsonElement>> = db.answers().observe(widgetId).distinctUntilChanged().map { rows ->
        rows.associate { it.id.substringAfter('/') to Json.parseToJsonElement(it.body) }
    }

    suspend fun setAnswer(widgetId: String, name: String, answer: JsonElement) = db.answers().upsert(StoredAnswer("$widgetId/$name", answer.toString()))

    /** Everything that was ever filled in, to see which photos are still in use. */
    suspend fun answers(): List<JsonElement> = db.answers().all().map { Json.parseToJsonElement(it.body) }

    /** When each timer of a widget will have run out, in milliseconds. Null for one that stands still. */
    suspend fun timerEnds(widgetId: String): Map<String, Long?> = get(widgetId)?.let { motionOf(it.json) }?.sources.orEmpty()
        .mapNotNull { (name, source) -> (source as? TimerSource)?.let { name to Own.end(it, answer(widgetId, name)) } }.toMap()

    /** Puts drawings on top of each other as one new widget and returns its id. One that is saved, with an id, brings along what was counted and filled in. */
    suspend fun stack(cards: List<Pair<String?, String>>): String {
        val json = buildJsonObject {
            put("name", STACK)
            putJsonArray("stack") { cards.forEach { (_, json) -> add(motionOf(json)!!.root) } }
        }
        val id = add(json.toString())
        db.withTransaction {
            cards.forEachIndexed { i, (card, _) ->
                if (card == null) return@forEachIndexed
                db.counts().of(card).forEach { db.counts().upsert(it.copy(id = "$id/$i/${it.id.substringAfter('/')}")) }
                db.answers().all().filter { it.id.startsWith("$card/") }.forEach { db.answers().upsert(it.copy(id = "$id/$i/${it.id.substringAfter('/')}")) }
            }
        }
        return id
    }

    private suspend fun change(countId: String, period: LocalDate, by: (Double) -> Double): Double {
        val current = db.counts().get(countId, period.toString()) ?: 0.0
        db.counts().upsert(StoredCount(countId, period.toString(), by(current)))
        return current
    }

    /** Reads what is due for every widget on the home screen. False when something failed that may work soon. */
    suspend fun refreshPlaced(): Boolean = withContext(Dispatchers.Default) {
        val ok = refresh(placedSources(), force = false)
        prune()
        ok
    }

    /** Each source is read once, however many widgets show it. The last good data stays when that fails. */
    suspend fun refresh(sources: Collection<Source>, force: Boolean): Boolean = withContext(Dispatchers.Default) {
        coroutineScope {
            sources.distinctBy { it.key ?: it }.map { source ->
                async {
                    when (source) {
                        is NetworkSource -> download(source, force)
                        is DeviceSource -> read(source.key!!) { readDevice() }
                        is CalendarSource -> read(source.key!!) { readCalendar(source.days, now()) }
                        is StepsSource -> countSteps()
                        is MusicSource -> musicLock.withLock { read(source.key!!) { readMusic() } }
                        is HealthSource -> measure(source, force)
                        is CounterSource, is OwnSource -> Outcome.DONE
                    }
                }
            }.awaitAll()
        }.none { it == Outcome.FAILED }
    }

    private suspend fun download(source: NetworkSource, force: Boolean): Outcome {
        val key = source.cacheKey
        val time = now().toInstant().toEpochMilli()
        val cached = db.responses().get(key)
        if (!force && !RefreshPlanner.isDue(source.refreshMinutes, cached?.fetchedAt, time)) return Outcome.DONE
        return when (val result = fetch(source)) {
            is FetchResult.Success -> {
                db.responses().upsert(CachedResponse(key, result.body.decodeToString(), time, null))
                Outcome.DONE
            }
            is FetchResult.Failure -> {
                val failed = !result.mayPass || isOnline()
                db.responses().upsert(CachedResponse(key, cached?.body, cached?.fetchedAt, result.message, failed))
                Outcome.FAILED
            }
        }
    }

    /** Health Connect answers only so often a day, and a watch seldom has anything new sooner. */
    private suspend fun measure(source: HealthSource, force: Boolean): Outcome {
        val key = source.key!!
        val stored = db.responses().get(key)
        if (!force && !RefreshPlanner.isDue(MIN_REFRESH_MINUTES, stored?.fetchedAt, now().toInstant().toEpochMilli())) return Outcome.DONE
        return read(key) {
            readHealth(source) ?: if (stored?.body != null) null else throw UnavailableException("Health Connect did not answer. Open Tessera and try again")
        }
    }

    /** When [read] gives nothing, what was there before stays. */
    private suspend fun read(key: String, read: suspend () -> JsonObject?): Outcome {
        try {
            val data = withContext(Dispatchers.IO) { read() } ?: return Outcome.DONE
            db.responses().upsert(CachedResponse(key, data.toString(), now().toInstant().toEpochMilli(), null))
        } catch (e: UnavailableException) {
            unavailable(key, e.message)
        }
        return Outcome.DONE
    }

    /** Trying again soon would not help, so this does not count as failed. */
    private suspend fun unavailable(key: String, message: String) =
        db.responses().upsert(CachedResponse(key, null, null, message, failed = true))

    /** The sensor counts from the last restart, so its row holds the last reading and the steps go to the counts. */
    private suspend fun countSteps(): Outcome = stepsLock.withLock {
        val reading = try {
            readSteps()
        } catch (e: UnavailableException) {
            unavailable(STEPS, e.message)
            return Outcome.DONE
        }
        val row = db.responses().get(STEPS)
        if (reading == null) {
            if (row?.body == null) unavailable(STEPS, "The step counter has not answered yet. Walk a little and refresh")
            return Outcome.DONE
        }
        val time = now()
        val millis = time.toInstant().toEpochMilli()
        db.withTransaction {
            val last = row?.body?.let { Json.parseToJsonElement(it).jsonArray }?.map { it.jsonPrimitive.long }
                ?.let { (sinceBoot, bootedAt) -> StepReading(sinceBoot, bootedAt) }
            val taken = Steps.taken(last, reading)
            // After a gap that began before midnight, only today's share of the steps is today's.
            val since = maxOf(row?.fetchedAt ?: millis, reading.bootedAt)
            val midnight = time.toLocalDate().atStartOfDay(time.zone).toInstant().toEpochMilli()
            val steps = if (since >= midnight) taken else taken * (millis - midnight) / (millis - since)
            change(STEPS, time.toLocalDate()) { it + steps }
            db.responses().upsert(CachedResponse(STEPS, "[${reading.sinceBoot},${reading.bootedAt}]", millis, null))
        }
        Outcome.DONE
    }

    /** Drops what no saved widget asks for any more. One that is still being made may need what was fetched today. */
    private suspend fun prune() {
        val keys = db.widgets().all().flatMap { saved -> motionOf(saved.json)?.sources?.values.orEmpty().mapNotNull { it.key } }
        db.responses().deleteExcept(keys.distinct(), now().minusDays(1).toInstant().toEpochMilli())
    }

    /** The row in the responses table, for sources that have one. */
    private val Source.key: String?
        get() = when (this) {
            is NetworkSource -> cacheKey
            is DeviceSource -> "device"
            is CalendarSource -> "calendar:$days"
            is StepsSource -> STEPS
            is MusicSource -> "music"
            // The goal is not part of it, so that widgets with different ones share what was read.
            is SleepSource -> "sleep"
            is HeartSource -> "heart"
            is WorkoutsSource -> "workouts"
            is CounterSource, is OwnSource -> null
        }

    private fun withGoal(body: String, goal: Double) = JsonObject(Json.parseToJsonElement(body).jsonObject + ("goal" to JsonPrimitive(goal)))

    private fun countId(widgetId: String?, name: String, source: Source): String? = when (source) {
        is CounterSource -> widgetId?.let { "$it/$name" }
        is StepsSource -> STEPS
        else -> null
    }

    private companion object {
        const val STACK = "Stack"
        val TIME = Regex("""\b(hour|minutes?|second|until|clock|time)\b|_(left|passed)\b""")
    }
}

/** The drawing in [json], or null when there is none. */
fun motionOf(json: String): Motion? = (Motion.parse(json) as? Parsed.Right)?.motion

/** The same drawing with the weather of another [place], also where it writes the name of the old one. */
fun withPlace(json: String, place: String): String {
    val motion = motionOf(json) ?: return json
    val old = motion.sources.values.filterIsInstance<WeatherSource>().flatMap { listOf(it.place, it.place.substringBefore(',')) }.map { it.trim().lowercase() }
    fun changed(key: String?, element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.mapValues { (name, value) -> changed(name, value) })
        is JsonArray -> JsonArray(element.map { changed(null, it) })
        is JsonPrimitive ->
            if (!element.isString || element.content.trim().lowercase() !in old) element
            else JsonPrimitive(if (key == "place") place else place.substringBefore(',').trim())
    }
    return changed(null, motion.root).toString()
}
