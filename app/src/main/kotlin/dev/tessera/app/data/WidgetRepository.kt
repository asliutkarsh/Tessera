package dev.tessera.app.data

import android.graphics.Bitmap
import androidx.room.withTransaction
import dev.tessera.core.AlertState
import dev.tessera.core.Alerts
import dev.tessera.core.CalendarSource
import dev.tessera.core.CounterReset
import dev.tessera.core.CounterSource
import dev.tessera.core.Counters
import dev.tessera.core.DeviceSource
import dev.tessera.core.FetchResult
import dev.tessera.core.FormatContext
import dev.tessera.core.NetworkSource
import dev.tessera.core.ParseResult
import dev.tessera.core.PhotoCard
import dev.tessera.core.RefreshPlanner
import dev.tessera.core.RenderedCard
import dev.tessera.core.RenderedWidget
import dev.tessera.core.Renderer
import dev.tessera.core.Sample
import dev.tessera.core.Source
import dev.tessera.core.SourceFetcher
import dev.tessera.core.SourceSnapshot
import dev.tessera.core.StaticSource
import dev.tessera.core.StepReading
import dev.tessera.core.Steps
import dev.tessera.core.StepsSource
import dev.tessera.core.TemplateParser
import dev.tessera.core.Track
import dev.tessera.core.WidgetTemplate
import dev.tessera.core.cacheKey
import dev.tessera.core.rotateMinutes
import dev.tessera.core.trackedValue
import dev.tessera.core.tracks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.UUID

/** Everything needed to draw one widget. The home screen and the in-app preview both start from this. */
data class WidgetState(
    val widget: RenderedWidget,
    val page: Int,
    val photo: Bitmap?,
    /** Source name to what went wrong the last time it was fetched. */
    val errors: Map<String, String>,
    /** Sources that have never been fetched. */
    val missing: Set<String>,
    /** What each source holds. Samples stay out. */
    val data: Map<String, SourceSnapshot> = emptyMap(),
) {
    val card: RenderedCard get() = widget.cards[page]
}

@OptIn(ExperimentalCoroutinesApi::class)
class WidgetRepository(
    private val db: TesseraDatabase,
    private val fetcher: SourceFetcher,
    private val images: ImageStore,
    private val notifier: AlertNotifier,
    private val readDevice: () -> JsonObject,
    private val readCalendar: (days: Int, now: ZonedDateTime) -> JsonObject,
    private val readSteps: suspend () -> StepReading?,
    private val isOnline: () -> Boolean,
    private val format: () -> FormatContext,
) {
    /** Everything a template can show, as it is stored right now. */
    private class Stored(
        val data: Map<String, SourceSnapshot>,
        val errors: Map<String, String>,
        val failed: Set<String>,
        val history: Map<String, List<Sample>>,
        /** Counters that have never been used. */
        val untouched: Set<String>,
        val format: FormatContext,
    )

    private class Response(val row: CachedResponse) {
        val snapshot: SourceSnapshot? =
            if (row.body == null || row.fetchedAt == null) null else SourceSnapshot(Json.parseToJsonElement(row.body), row.fetchedAt)
    }

    private enum class Outcome { FRESH, UNCHANGED, FAILED }

    val templates: Flow<List<SavedTemplate>> = db.templates().observeAll()

    /** Changes when the same data has to be drawn again, because the time is part of what is shown. */
    private val redraws = MutableStateFlow(0)

    /** Two readings stored in the wrong order would look like a restart of the phone. */
    private val stepsLock = Mutex()

    suspend fun template(id: String): SavedTemplate? = db.templates().get(id)

    /** Saves a valid template and returns its id. */
    suspend fun save(id: String?, json: String): String {
        val template = requireNotNull(parse(json)) { "Only valid templates can be saved" }
        val saved = SavedTemplate(id ?: UUID.randomUUID().toString(), template.name, json, format().now)
        db.templates().upsert(saved)
        return saved.id
    }

    /** Counts stay: they are the user's own data, and another template can go on with them. */
    suspend fun delete(id: String) {
        db.templates().delete(id)
        db.placements().deleteFor(id)
    }

    suspend fun place(appWidgetId: Int, templateId: String) =
        db.placements().upsert(Placement(appWidgetId, templateId, turnedAt = format().now))

    suspend fun placement(appWidgetId: Int): Placement? = db.placements().get(appWidgetId)

    suspend fun removePlacement(appWidgetId: Int) = db.placements().delete(appWidgetId)

    suspend fun turnPage(appWidgetId: Int, by: Int) = db.placements().turn(appWidgetId, by, format().now)

    /** Adds to a counter, or sets it back to zero when [amount] is null. */
    suspend fun count(counterId: String, resets: CounterReset, amount: Double?) = withContext(Dispatchers.Default) {
        val period = Counters.period(resets, format().today)
        // One transaction, so that quick taps on two widgets are all counted.
        db.withTransaction { change(counterId, period) { Counters.apply(it, amount) } }
        // A template with only counters is never refreshed, so its alerts would have to wait until midnight.
        placed().filterValues { template -> template.sources.values.any { it is CounterSource && it.id == counterId } }
            .forEach { (id, template) -> checkAlerts(id, template) }
    }

    private suspend fun change(countId: String, period: LocalDate, by: (Double) -> Double) {
        val current = db.counts().get(countId, period.toString()) ?: 0.0
        db.counts().upsert(StoredCount(countId, period.toString(), by(current)))
    }

    suspend fun placedTemplates(): List<WidgetTemplate> = placed().values.toList()

    private suspend fun placed(): Map<String, WidgetTemplate> =
        db.templates().placed().mapNotNull { saved -> parse(saved.json)?.let { saved.id to it } }.toMap()

    /** What a widget on the home screen shows, or null when it has no template. */
    fun observePlaced(appWidgetId: Int): Flow<WidgetState?> =
        db.placements().observe(appWidgetId).distinctUntilChanged().flatMapLatest { placement ->
            if (placement == null) return@flatMapLatest flowOf(null)
            db.templates().observe(placement.templateId).distinctUntilChanged().flatMapLatest { saved ->
                val template = saved?.let { parse(it.json) }
                if (template == null) flowOf(null) else observe(template, placement.page)
            }
        }.distinctUntilChanged().flowOn(Dispatchers.Default)

    fun observe(template: WidgetTemplate, page: Int = 0, useSamples: Boolean = false): Flow<WidgetState> {
        val photos = if (template.cards.any { it is PhotoCard }) images.version else flowOf(0)
        return combine(stored(template), photos) { stored, _ ->
            // A counter at zero says little about how a widget will look.
            val shownData = if (useSamples) stored.data - stored.untouched else stored.data
            val widget = Renderer.render(template, shownData, stored.format, useSamples, stored.failed, stored.history)
            val shown = page.mod(widget.cards.size)
            WidgetState(
                widget = widget,
                page = shown,
                photo = (widget.cards[shown] as? RenderedCard.Photo)?.image?.let { images.load(it) },
                errors = stored.errors,
                missing = template.sources.keys - stored.data.keys,
                data = stored.data,
            )
        }.flowOn(Dispatchers.Default)
    }

    /** Follows only the tables that [template] uses, because a gallery observes many templates at once. */
    private fun stored(template: WidgetTemplate): Flow<Stored> = flow {
        val keys = template.sources.mapNotNull { (name, source) -> source.key?.let { name to it } }.toMap()
        val counters = template.sources.mapNotNull { (name, source) -> source.countId?.let { name to it } }.toMap()
        emitAll(
            combine(responses(keys.values), counts(counters.values), history(template.tracks), redraws) { responses, counts, history, _ ->
                val format = format()
                val rows = keys.mapNotNull { (name, key) -> responses[key]?.let { name to it } }.toMap()
                fun count(name: String, goal: Double?, resets: CounterReset, at: Long) =
                    SourceSnapshot(Counters.data(goal, resets, counts[counters[name]].orEmpty(), format.today), at)
                Stored(
                    data = template.sources.mapNotNull { (name, source) ->
                        val snapshot = when (source) {
                            is StaticSource -> SourceSnapshot(source.data, format.now)
                            is CounterSource -> count(name, source.goal, source.resets, format.now)
                            is StepsSource -> rows[name]?.snapshot?.let { count(name, source.goal, CounterReset.DAILY, it.fetchedAt) }
                            else -> rows[name]?.snapshot
                        }
                        snapshot?.let { name to it }
                    }.toMap(),
                    errors = rows.mapNotNull { (name, response) -> response.row.error?.let { name to it } }.toMap(),
                    failed = rows.filterValues { it.row.failed }.keys,
                    history = history,
                    untouched = counters.filter { (name, id) -> template.sources[name] is CounterSource && counts[id] == null }.keys,
                    format = format,
                )
            },
        )
    }

    private fun responses(keys: Collection<String>): Flow<Map<String, Response>> =
        if (keys.isEmpty()) flowOf(emptyMap())
        else db.responses().observe(keys.distinct()).distinctUntilChanged().map { rows -> rows.associate { it.key to Response(it) } }

    private fun counts(ids: Collection<String>): Flow<Map<String, Map<LocalDate, Double>>> =
        if (ids.isEmpty()) flowOf(emptyMap())
        else db.counts().observe(ids.distinct()).distinctUntilChanged().map { rows ->
            rows.groupBy { it.id }.mapValues { (_, counts) -> counts.associate { LocalDate.parse(it.period) to it.count } }
        }

    private fun history(tracks: List<Track>): Flow<Map<String, List<Sample>>> =
        if (tracks.isEmpty()) flowOf(emptyMap())
        else db.points().observe(tracks.map { it.key }.distinct(), since = format().now - tracks.maxOf { it.days } * DAY_MILLIS)
            .distinctUntilChanged()
            .map { rows -> rows.groupBy({ it.key }) { Sample(it.at, it.value) } }

    /** Call when the date or the time zone has changed, which no table can tell. */
    fun redraw() = redraws.update { it + 1 }

    /** Refreshes what is due on every placed widget, and turns the decks whose time has come. */
    suspend fun refreshPlaced(): Boolean = withContext(Dispatchers.Default) {
        val templates = placed()
        val ok = templates.map { (id, template) -> refreshSaved(id, template, force = false, isPlaced = true) }.all { it }
        val now = format().now
        db.placements().all().forEach { placement ->
            val minutes = templates[placement.templateId]?.rotateMinutes ?: return@forEach
            if (RefreshPlanner.isDue(minutes, placement.turnedAt, now)) turnPage(placement.appWidgetId, 1)
        }
        prune()
        ok
    }

    suspend fun refresh(templateId: String): Boolean = withContext(Dispatchers.Default) {
        val template = template(templateId)?.let { parse(it.json) } ?: return@withContext true
        refreshSaved(templateId, template, force = true, isPlaced = db.placements().all().any { it.templateId == templateId })
    }

    /**
     * Returns false when something could not be fetched and may be soon. The last good data stays in place.
     * This one is for a template that is being edited, so it records nothing and notifies nobody.
     */
    suspend fun refresh(template: WidgetTemplate, force: Boolean): Boolean = withContext(Dispatchers.Default) {
        val outcomes = refreshSources(template, force)
        refreshPhotos(template, stored(template).first(), force) && Outcome.FAILED !in outcomes
    }

    private suspend fun refreshSaved(id: String, template: WidgetTemplate, force: Boolean, isPlaced: Boolean): Boolean {
        val outcomes = refreshSources(template, force)
        val stored = stored(template).first()
        // A value from an earlier refresh was written down then.
        if (Outcome.FAILED !in outcomes && (outcomes.isEmpty() || Outcome.FRESH in outcomes)) record(template, stored)
        if (isPlaced) checkAlerts(id, template)
        return refreshPhotos(template, stored, force) && Outcome.FAILED !in outcomes
    }

    private suspend fun record(template: WidgetTemplate, stored: Stored) {
        template.tracks.forEach { track ->
            val value = Renderer.trackedValue(template, track, stored.data, stored.format) ?: return@forEach
            db.points().add(track.key, stored.format.now, value, gap = POINT_GAP_MILLIS)
        }
    }

    /** For a template on the home screen. */
    private suspend fun checkAlerts(id: String, template: WidgetTemplate) {
        // Not even remembered as seen, or an alert that is already true would stay silent once notifications are allowed.
        if (template.alerts.isEmpty() || !notifier.isAllowed) return
        val stored = stored(template).first()
        val due = db.withTransaction {
            Alerts.check(id, template, stored.data, stored.format, stored.failed).filter { check ->
                val last = db.alerts().get(check.key)?.let { AlertState(it.active, it.notifiedAt) }
                val decision = Alerts.decide(check, last, stored.format.now)
                db.alerts().upsert(StoredAlert(check.key, decision.state.active, decision.state.notifiedAt))
                decision.notify
            }
        }
        due.forEach(notifier::show)
    }

    /** An image address can depend on what was just fetched, so images have to come second. */
    private suspend fun refreshPhotos(template: WidgetTemplate, stored: Stored, force: Boolean): Boolean = coroutineScope {
        if (template.cards.none { it is PhotoCard }) return@coroutineScope true
        Renderer.render(template, stored.data, stored.format, failed = stored.failed).cards
            .mapNotNull { (it as? RenderedCard.Photo)?.image }
            .map { async { images.refresh(it, force) } }.awaitAll().all { it }
    }

    /** One outcome for each source that is not simply known. */
    private suspend fun refreshSources(template: WidgetTemplate, force: Boolean): List<Outcome> = coroutineScope {
        template.sources.values.map { source ->
            async {
                when (source) {
                    is NetworkSource -> download(source, force)
                    is DeviceSource -> read(source.key!!) { readDevice() }
                    is CalendarSource -> read(source.key!!) { readCalendar(source.days, format().zoned) }
                    is StepsSource -> countSteps()
                    is StaticSource, is CounterSource -> null
                }
            }
        }.awaitAll().filterNotNull()
    }

    private suspend fun download(source: NetworkSource, force: Boolean): Outcome {
        val key = source.cacheKey
        val now = format().now
        val cached = db.responses().get(key)
        if (!force && !RefreshPlanner.isDue(source.refreshMinutes, cached?.fetchedAt, now)) return Outcome.UNCHANGED
        return when (val result = fetcher.fetch(source)) {
            is FetchResult.Success -> {
                db.responses().upsert(CachedResponse(key, result.body.decodeToString(), now, null))
                Outcome.FRESH
            }
            is FetchResult.Failure -> {
                val failed = !result.noAnswer || isOnline()
                db.responses().upsert(CachedResponse(key, cached?.body, cached?.fetchedAt, result.message, failed))
                Outcome.FAILED
            }
        }
    }

    private suspend fun read(key: String, read: () -> JsonObject): Outcome = try {
        val data = withContext(Dispatchers.IO) { read() }
        db.responses().upsert(CachedResponse(key, data.toString(), format().now, null))
        Outcome.FRESH
    } catch (e: UnavailableException) {
        unavailable(key, e.message)
    }

    private suspend fun unavailable(key: String, message: String): Outcome {
        db.responses().upsert(CachedResponse(key, null, null, message, failed = true))
        return Outcome.UNCHANGED
    }

    /** The sensor counts from the last restart, so its row holds the last reading and the steps go to the counts. */
    private suspend fun countSteps(): Outcome = stepsLock.withLock {
        val reading = try {
            readSteps()
        } catch (e: UnavailableException) {
            return unavailable(STEPS, e.message)
        }
        val row = db.responses().get(STEPS)
        if (reading == null) {
            return if (row?.body != null) Outcome.UNCHANGED
            else unavailable(STEPS, "The step counter has not answered yet. Walk a little and refresh")
        }
        val format = format()
        db.withTransaction {
            val last = row?.body?.let { Json.parseToJsonElement(it).jsonArray }?.map { it.jsonPrimitive.long }
                ?.let { (sinceBoot, bootedAt) -> StepReading(sinceBoot, bootedAt) }
            val taken = Steps.taken(last, reading)
            // After a gap that began before midnight, only today's share of the steps is today's.
            val since = maxOf(row?.fetchedAt ?: format.now, reading.bootedAt)
            val midnight = format.today.atStartOfDay(format.zone).toInstant().toEpochMilli()
            val steps = if (since >= midnight) taken else taken * (format.now - midnight) / (format.now - since)
            change(STEPS, format.today) { it + steps }
            db.responses().upsert(CachedResponse(STEPS, "[${reading.sinceBoot},${reading.bootedAt}]", format.now, null))
        }
        Outcome.FRESH
    }

    /** Drops what no saved template asks for any more. A widget that is still being made may need what was fetched today. */
    private suspend fun prune() {
        val saved = db.templates().all().mapNotNull { saved -> parse(saved.json)?.let { saved.id to it } }
        val format = format()
        db.responses().deleteExcept(saved.flatMap { (_, template) -> template.sources.values.mapNotNull { it.key } }.distinct(), format.now - DAY_MILLIS)
        db.points().deleteExcept(saved.flatMap { (_, template) -> template.tracks.map { it.key } }.distinct(), format.now - 90 * DAY_MILLIS)
        db.alerts().deleteExcept(saved.flatMap { (id, template) -> Alerts.check(id, template, emptyMap(), format).map { it.key } })
    }

    /** The row in the responses table, for sources that have one. */
    private val Source.key: String?
        get() = when (this) {
            is NetworkSource -> cacheKey
            is DeviceSource -> "device"
            is CalendarSource -> "calendar:$days"
            is StepsSource -> STEPS
            is StaticSource, is CounterSource -> null
        }

    private val Source.countId: String?
        get() = when (this) {
            is CounterSource -> id
            is StepsSource -> STEPS
            else -> null
        }

    private val FormatContext.zoned: ZonedDateTime get() = Instant.ofEpochMilli(now).atZone(zone)
    private val FormatContext.today: LocalDate get() = zoned.toLocalDate()

    private fun parse(json: String): WidgetTemplate? = (TemplateParser.parse(json) as? ParseResult.Valid)?.template

    private companion object {
        /** Not a valid id for a counter, so no template can add to the steps. */
        const val STEPS = "@steps"
        const val DAY_MILLIS = 24 * 60 * 60_000L
        const val POINT_GAP_MILLIS = 10 * 60_000L
    }
}
