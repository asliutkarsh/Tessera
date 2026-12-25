package dev.tessera.app.ui

import android.util.LruCache
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.tessera.app.R
import dev.tessera.app.graph
import dev.tessera.core.FetchResult
import dev.tessera.core.RestFetcher
import dev.tessera.core.share.Community
import dev.tessera.core.share.CommunityWidget
import dev.tessera.core.share.ShareLink
import dev.tessera.core.share.SharedWidget
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** What people have published. It asks the network for a list, and for a drawing when that comes into view. */
class CommunityModel(http: OkHttpClient) : ViewModel() {
    private val rest = RestFetcher(http)
    private val drawings = object : LruCache<String, String>(MEMORY) {
        override fun sizeOf(key: String, value: String) = value.length
    }
    private var all by mutableStateOf<List<Pair<CommunityWidget, GridItem>>?>(null)
    private var broken by mutableStateOf(emptySet<String>())
    private var loadedAt = 0L
    private var job: Job? = null

    var hasFailed by mutableStateOf(false)
        private set

    /** Null while there is nothing to type into. */
    var search by mutableStateOf<String?>(null)

    /** Null until they are there. */
    val widgets: List<GridItem>?
        get() = all?.filter { (widget, _) -> widget.id !in broken && widget.matches(search.orEmpty().trim()) }?.map { it.second }

    /** Asks for the list, unless it was only just loaded. The old one stays until the new one is there. */
    fun load() {
        if (job?.isActive == true || System.currentTimeMillis() - loadedAt in 0 until FRESH) return
        hasFailed = false
        job = viewModelScope.launch {
            val list = (rest.fetch(Community.HOME + "index.json", maxBytes = MAX_LIST) as? FetchResult.Success)?.let {
                withContext(Dispatchers.Default) { Community.read(it.body.decodeToString()) }
            }
            if (list == null) {
                hasFailed = true
                return@launch
            }
            broken = emptySet()
            all = list.map { it to item(it) }
            loadedAt = System.currentTimeMillis()
        }
    }

    private fun item(widget: CommunityWidget) =
        GridItem("community-${widget.id}", null, null, widget.name, widget.width, widget.height, null, by = widget.by) { drawingInTime(widget) }

    /** Goes on trying for as long as somebody looks at its place, because a connection comes and goes. */
    private suspend fun drawingInTime(widget: CommunityWidget): String? {
        while (widget.id !in broken) {
            drawing(widget)?.let { return it }
            delay(RETRY)
        }
        return null
    }

    /** Null if it cannot be had now. One that is broken or not the one from the list leaves the screen. */
    private suspend fun drawing(widget: CommunityWidget): String? {
        drawings[widget.id]?.let { return it }
        val result = rest.fetch("${Community.HOME}widgets/${widget.id}.json", maxBytes = MAX_DRAWING)
        if (result is FetchResult.Failure && result.mayPass) return null
        val shared = (result as? FetchResult.Success)?.let { SharedWidget.open(it.body.decodeToString()) } as? SharedWidget
        if (shared == null || abs(shared.motion.width - widget.width) > 1 || abs(shared.motion.height - widget.height) > 1) {
            withContext(Dispatchers.Main) { broken = broken + widget.id }
            return null
        }
        return shared.json.also { drawings.put(widget.id, it) }
    }

    /** The widget to look at. Null if it cannot be had now. */
    suspend fun open(item: GridItem): Shared? {
        val widget = all?.find { it.second === item }?.first ?: return null
        return withContext(Dispatchers.IO) { drawing(widget)?.let { Shared(ShareLink.pack(it), widget.id, widget.by) } }
    }

    private companion object {
        /** In characters of the drawings. */
        const val MEMORY = 4 * 1024 * 1024
        const val MAX_LIST = 2 * 1024 * 1024L
        const val MAX_DRAWING = 600 * 1024L

        /** In milliseconds. GitHub itself notices changes no sooner. */
        const val FRESH = 5 * 60 * 1000L
        const val RETRY = 5_000L
    }
}

@Composable
fun CommunityScreen(onBack: () -> Unit, onOpen: (Shared) -> Unit, model: CommunityModel = viewModel { CommunityModel(app.graph.http) }) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = rememberLazyGridState()
    LaunchedEffect(model) { model.load() }
    val widgets = model.widgets
    Page(
        title = "Community",
        onBack = onBack,
        actions = {
            if (!widgets.isNullOrEmpty() && model.search == null) IconButton(onClick = { model.search = "" }) { Icon(painterResource(R.drawable.ic_search), contentDescription = "Search") }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).consumeWindowInsets(padding).imePadding()) {
            if (model.search != null) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                    SearchField({ model.search.orEmpty() }, onChange = { model.search = it; state.requestScrollToItem(0) }, onClose = { model.search = null })
                }
            }
            WidgetGrid(Modifier.fillMaxSize(), PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = padding.calculateBottomPadding() + 24.dp), state, isReady = widgets != null || model.hasFailed) {
                if (model.search == null) wide("about") { Hint("Widgets that other people made. They are loaded from GitHub only when you open this screen, and nothing about you is sent.") }
                when {
                    widgets == null && model.hasFailed -> wide("failed") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            NoticeText(Notice("The widgets could not be loaded. Check your connection and try again.", isError = true))
                            OutlinedButton(onClick = model::load) { Text("Try again") }
                        }
                    }
                    widgets == null -> wide("loading") { LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 24.dp).semantics { contentDescription = "Loading" }) }
                    widgets.isNotEmpty() -> widgets(widgets) { item ->
                        scope.launch {
                            val shared = model.open(item)
                            if (shared != null) onOpen(shared) else Toast.makeText(context, "This one could not be loaded. Check your connection.", Toast.LENGTH_LONG).show()
                        }
                    }
                    model.search.isNullOrBlank() -> wide("empty") { Text("Nothing here yet. Be the first: open one of your widgets, tap Share, and publish it.") }
                    else -> wide("nothing") { Text("Nobody has published such a widget yet.") }
                }
            }
        }
    }
}
