package dev.tessera.app.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.tessera.app.data.WidgetState
import dev.tessera.app.graph
import dev.tessera.app.widget.TesseraWidget
import dev.tessera.app.work.RefreshWorker
import dev.tessera.core.FetchResult
import dev.tessera.core.ImportLink
import dev.tessera.core.ParseResult
import dev.tessera.core.Sharing
import dev.tessera.core.TemplateParser
import dev.tessera.core.Theme
import dev.tessera.core.WidgetTemplate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What is open in the editor. [savedId] is null until it is saved for the first time. */
data class Draft(val savedId: String?, val original: String, val json: String) {
    val changed: Boolean get() = savedId == null || json != original
}

/** What made a change. Typing or dragging a slider is one step to undo, however many changes it makes. */
enum class ChangeKind { TYPING, STYLE, OTHER }

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    private val repository = app.graph.repository

    val widgets: StateFlow<List<GalleryItem>> = repository.templates
        .map { list -> list.mapNotNull { it.toGalleryItem() } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val presets: StateFlow<List<GalleryItem>> = flow { emit(loadPresets(app)) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Compose state rather than a flow: a text field has to see its own edits in the same frame. */
    var draft by mutableStateOf(restoreDraft())
        private set

    var deckPage by mutableIntStateOf(0)
        private set

    var isFetching by mutableStateOf(false)
        private set

    /** Earlier versions of the draft. They stay in memory only: saved state is far too small for them. */
    private val past = mutableStateListOf<String>()
    private var lastChange: ChangeKind? = null
    val canUndo: Boolean get() = past.isNotEmpty()

    val access = AccessAsker(app, ::onAllowed)

    /** The import dialog's text, or null while it is closed. */
    var importText by mutableStateOf<String?>(null)

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    val parsed: StateFlow<ParseResult?> = snapshotFlow { draft?.json }
        .map { json -> json?.let(TemplateParser::parse) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** While the JSON is being edited it is often broken, so the last version that worked stays up. */
    val preview: StateFlow<WidgetState?> = combine(
        parsed.scan(null as WidgetTemplate?) { last, result ->
            when (result) {
                null -> null
                is ParseResult.Valid -> result.template
                is ParseResult.Invalid -> last
            }
        },
        snapshotFlow { deckPage },
        ::Pair,
    ).distinctUntilChanged().flatMapLatest { (template, page) ->
        if (template == null) flowOf(null) else repository.observe(template, page, useSamples = true)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val data = DataEditor(this, app, viewModelScope)

    fun open(item: GalleryItem) = open(Draft(item.id, item.json, item.json))

    fun openNew() = open(Draft(null, STARTER, STARTER))

    private fun open(draft: Draft?) {
        deckPage = 0
        past.clear()
        lastChange = null
        access.reset()
        data.reset()
        update(draft)
    }

    fun close() = open(null)

    fun edit(json: String, kind: ChangeKind = ChangeKind.TYPING) {
        val current = draft ?: return
        if (json == current.json) return
        if (kind == ChangeKind.OTHER || kind != lastChange) {
            past += current.json
            if (past.size > MAX_UNDO) past.removeAt(0)
        }
        lastChange = kind
        update(current.copy(json = json))
    }

    fun undo() {
        val json = past.lastOrNull() ?: return
        past.removeAt(past.lastIndex)
        lastChange = null
        update(draft?.copy(json = json))
        data.onUndo()
    }

    fun turnPage() {
        deckPage++
    }

    fun setTheme(theme: Theme) = editValid(ChangeKind.STYLE) { Sharing.withTheme(it, theme) }

    fun pickPhoto(uri: Uri) {
        viewModelScope.launch {
            val image = getApplication<Application>().graph.images.import(uri)
            if (image == null) _messages.send("That photo could not be read") else editValid { Sharing.withPhoto(it, image) }
        }
    }

    /** Only ever called from a button: a template from someone else must not reach the network by being opened. */
    fun fetch() {
        val template = validTemplate() ?: return
        if (isFetching) return
        isFetching = true
        viewModelScope.launch {
            try {
                repository.refresh(template, force = true)
            } finally {
                isFetching = false
            }
        }
    }

    /** Saves the draft, then calls [then] with its id. */
    fun save(then: suspend (String) -> Unit = {}) {
        val current = draft ?: return
        if (validTemplate() == null) return
        viewModelScope.launch {
            val id = repository.save(current.savedId, current.json)
            // Typing may have continued in the meantime, so only what was saved is marked as saved.
            draft?.let { update(it.copy(savedId = id, original = current.json)) }
            RefreshWorker.refreshNow(getApplication(), id)
            RefreshWorker.reschedule(getApplication())
            then(id)
        }
    }

    /** Without this, a widget on the home screen would go on asking for access until the next background run. */
    private fun onAllowed() {
        draft?.savedId?.let { RefreshWorker.refreshNow(getApplication(), it) }
        data.readPhone()
    }

    fun delete() {
        val id = draft?.savedId
        close()
        if (id == null) return
        viewModelScope.launch {
            repository.delete(id)
            // Nothing will refresh these widgets any more, so they have to be told now.
            TesseraWidget().updateAll(getApplication())
            RefreshWorker.reschedule(getApplication())
        }
    }

    fun export(): Sharing.Export? = if (validTemplate() == null) null else draft?.let { Sharing.export(it.json) }

    /** Accepts JSON, a web address, or a `tessera://` link. */
    fun import(text: String) {
        val trimmed = text.trim()
        if (trimmed.startsWith("{")) return openImported(trimmed)
        when (val link = ImportLink.parse(trimmed)) {
            null -> _messages.trySend("Paste a template, or an https:// link to one")
            is ImportLink.Inline -> openImported(link.json)
            is ImportLink.Remote -> viewModelScope.launch {
                val fetcher = getApplication<Application>().graph.fetcher
                when (val result = fetcher.fetch(link.url, maxBytes = TemplateParser.MAX_LENGTH.toLong())) {
                    is FetchResult.Success -> openImported(result.body.decodeToString())
                    is FetchResult.Failure -> _messages.send("Could not download it. ${result.message}")
                }
            }
        }
    }

    private fun openImported(json: String) {
        importText = null
        open(Draft(null, json, json))
    }

    fun message(text: String) {
        _messages.trySend(text)
    }

    /** The draft as it is this instant. [parsed] lags a little behind it. */
    fun validTemplate(): WidgetTemplate? =
        draft?.let { (TemplateParser.parse(it.json) as? ParseResult.Valid)?.template }

    fun editValid(kind: ChangeKind = ChangeKind.OTHER, change: (String) -> String) {
        if (validTemplate() != null) draft?.let { edit(change(it.json), kind) }
    }

    private fun update(value: Draft?) {
        draft = value
        // Saved state shares a buffer of about 1 MB with everything else. Overflowing it crashes the app.
        if ((value?.json?.length ?: 0) > TemplateParser.MAX_LENGTH) return
        saved["id"] = value?.savedId
        saved["original"] = value?.original
        saved["json"] = value?.json
    }

    private fun restoreDraft(): Draft? {
        val json: String = saved["json"] ?: return null
        return Draft(saved["id"], saved["original"] ?: json, json)
    }

    private companion object {
        const val MAX_UNDO = 30

        val STARTER = """
            {
              "schema": 1,
              "name": "New widget",
              "theme": { "mode": "dark", "accent": "#7CFFB2", "font": "sans", "weight": "medium", "radius": 24, "padding": 18 },
              "sources": {
                "my": {
                  "type": "static",
                  "data": { "value": 72, "goal": 100 }
                }
              },
              "layout": {
                "type": "metric",
                "label": "Progress",
                "value": "{{ ${'$'}my.value | percent }}",
                "caption": "Goal {{ ${'$'}my.goal }}",
                "progress": { "value": "{{ ${'$'}my.value }}", "max": "{{ ${'$'}my.goal }}" }
              }
            }
        """.trimIndent()
    }
}
