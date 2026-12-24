package dev.tessera.app.data

import android.graphics.Bitmap
import dev.tessera.core.DeviceSource
import dev.tessera.core.FetchResult
import dev.tessera.core.FormatContext
import dev.tessera.core.ParseResult
import dev.tessera.core.RefreshPlanner
import dev.tessera.core.RenderedCard
import dev.tessera.core.RenderedWidget
import dev.tessera.core.Renderer
import dev.tessera.core.RestFetcher
import dev.tessera.core.RestSource
import dev.tessera.core.Source
import dev.tessera.core.SourceSnapshot
import dev.tessera.core.StaticSource
import dev.tessera.core.TemplateParser
import dev.tessera.core.WidgetTemplate
import dev.tessera.core.cacheKey
import dev.tessera.core.rotateMinutes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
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
) {
    val card: RenderedCard get() = widget.cards[page]
}

@OptIn(ExperimentalCoroutinesApi::class)
class WidgetRepository(
    private val db: TesseraDatabase,
    private val fetcher: RestFetcher,
    private val images: ImageStore,
    private val readDevice: () -> JsonObject,
    private val format: () -> FormatContext,
) {
    val templates: Flow<List<SavedTemplate>> = db.templates().observeAll()

    suspend fun template(id: String): SavedTemplate? = db.templates().get(id)

    /** Saves a valid template and returns its id. */
    suspend fun save(id: String?, json: String): String {
        val template = requireNotNull(parse(json)) { "Only valid templates can be saved" }
        val saved = SavedTemplate(id ?: UUID.randomUUID().toString(), template.name, json, format().now)
        db.templates().upsert(saved)
        return saved.id
    }

    suspend fun delete(id: String) {
        db.templates().delete(id)
        db.placements().deleteFor(id)
    }

    suspend fun place(appWidgetId: Int, templateId: String) =
        db.placements().upsert(Placement(appWidgetId, templateId, turnedAt = format().now))

    suspend fun placement(appWidgetId: Int): Placement? = db.placements().get(appWidgetId)

    suspend fun removePlacement(appWidgetId: Int) = db.placements().delete(appWidgetId)

    suspend fun turnPage(appWidgetId: Int, by: Int) = db.placements().turn(appWidgetId, by, format().now)

    suspend fun placedTemplates(): List<WidgetTemplate> = db.templates().placed().mapNotNull { parse(it.json) }

    /** What a widget on the home screen shows, or null when it has no template. */
    fun observePlaced(appWidgetId: Int): Flow<WidgetState?> =
        db.placements().observe(appWidgetId).flatMapLatest { placement ->
            if (placement == null) return@flatMapLatest flowOf(null)
            db.templates().observe(placement.templateId).flatMapLatest { saved ->
                val template = saved?.let { parse(it.json) }
                if (template == null) flowOf(null) else observe(template, placement.page)
            }
        }.distinctUntilChanged().flowOn(Dispatchers.Default)

    fun observe(template: WidgetTemplate, page: Int = 0, useSamples: Boolean = false): Flow<WidgetState> {
        val keys = template.sources.mapNotNull { (name, source) -> source.key?.let { name to it } }.toMap()
        return combine(db.responses().observe(keys.values.distinct()), images.version) { responses, _ ->
            val byKey = responses.associateBy { it.key }
            val snapshots = keys.mapNotNull { (name, key) -> byKey[key]?.toSnapshot()?.let { name to it } }.toMap()
            val widget = Renderer.render(template, snapshots, format(), useSamples)
            val shown = page.mod(widget.cards.size)
            WidgetState(
                widget = widget,
                page = shown,
                photo = (widget.cards[shown] as? RenderedCard.Photo)?.image?.let { images.load(it) },
                errors = keys.mapNotNull { (name, key) -> byKey[key]?.error?.let { name to it } }.toMap(),
                missing = keys.keys - snapshots.keys,
            )
        }.flowOn(Dispatchers.Default)
    }

    /** Refreshes what is due on every placed widget, and turns the decks whose time has come. */
    suspend fun refreshPlaced(): Boolean {
        val templates = db.templates().placed().mapNotNull { saved -> parse(saved.json)?.let { saved.id to it } }.toMap()
        val ok = templates.values.map { refresh(it, force = false) }.all { it }
        val now = format().now
        db.placements().all().forEach { placement ->
            val minutes = templates[placement.templateId]?.rotateMinutes ?: return@forEach
            if (RefreshPlanner.isDue(minutes, placement.turnedAt, now)) turnPage(placement.appWidgetId, 1)
        }
        prune()
        return ok
    }

    suspend fun refresh(templateId: String): Boolean =
        template(templateId)?.let { parse(it.json) }?.let { refresh(it, force = true) } ?: true

    /** Returns false when something could not be fetched. The last good data stays in place. */
    suspend fun refresh(template: WidgetTemplate, force: Boolean): Boolean = coroutineScope {
        val fetched = template.sources.values.map { async { refresh(it, force) } }.awaitAll()
        // An image address can depend on what was just fetched, so images have to come second.
        val photos = Renderer.render(template, observedSnapshots(template), format()).cards
            .mapNotNull { (it as? RenderedCard.Photo)?.image }
            .map { async { images.refresh(it, force) } }.awaitAll()
        (fetched + photos).all { it }
    }

    private suspend fun refresh(source: Source, force: Boolean): Boolean {
        val key = source.key ?: return true
        val now = format().now
        if (source !is RestSource) {
            db.responses().upsert(CachedResponse(key, readDevice().toString(), now, null))
            return true
        }
        val cached = db.responses().get(key)
        if (!force && !RefreshPlanner.isDue(source.refreshMinutes, cached?.fetchedAt, now)) return true
        return when (val result = fetcher.fetchJson(source)) {
            is FetchResult.Success -> {
                db.responses().upsert(CachedResponse(key, result.body.decodeToString(), now, null))
                true
            }
            is FetchResult.Failure -> {
                db.responses().upsert(CachedResponse(key, cached?.body, cached?.fetchedAt, result.message))
                false
            }
        }
    }

    private suspend fun observedSnapshots(template: WidgetTemplate): Map<String, SourceSnapshot> {
        val keys = template.sources.mapNotNull { (name, source) -> source.key?.let { name to it } }
        val byKey = db.responses().observe(keys.map { it.second }).first().associateBy { it.key }
        return keys.mapNotNull { (name, key) -> byKey[key]?.toSnapshot()?.let { name to it } }.toMap()
    }

    /** Drops responses that no saved template asks for any more. */
    private suspend fun prune() {
        val used = db.templates().all().mapNotNull { parse(it.json) }
            .flatMap { template -> template.sources.values.mapNotNull { it.key } }
        db.responses().deleteExcept(used.distinct())
    }

    private fun CachedResponse.toSnapshot(): SourceSnapshot? =
        if (body == null || fetchedAt == null) null else SourceSnapshot(Json.parseToJsonElement(body), fetchedAt)

    private val Source.key: String?
        get() = when (this) {
            is RestSource -> cacheKey
            DeviceSource -> "device"
            is StaticSource -> null
        }

    private fun parse(json: String): WidgetTemplate? = (TemplateParser.parse(json) as? ParseResult.Valid)?.template
}
