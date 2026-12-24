package dev.tessera.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.tessera.app.data.AppSettings
import dev.tessera.app.graph
import dev.tessera.core.FetchResult
import dev.tessera.core.GalleryIndex
import dev.tessera.core.RestFetcher
import dev.tessera.core.sha256
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

sealed interface Community {
    data object NoAddress : Community
    data object Loading : Community
    /** [note] is set when these are from an earlier visit. */
    data class Shown(val items: List<GalleryItem>, val note: String? = null) : Community
    data class Failed(val message: String) : Community
}

class CommunityViewModel(
    private val settings: AppSettings,
    private val fetcher: RestFetcher,
    private val directory: File,
) : ViewModel() {
    val url = settings.galleryUrl

    var state by mutableStateOf<Community>(Community.Loading)
        private set

    private var loadedUrl: String? = null
    private var job: Job? = null

    /** Coming back from the editor keeps the list as it was, unless the address has changed since. */
    fun open() {
        if (url.value != loadedUrl) load()
    }

    fun load() {
        val url = url.value
        loadedUrl = url
        job?.cancel()
        if (url.isBlank()) {
            state = Community.NoAddress
            return
        }
        job = viewModelScope.launch {
            val file = File(directory, sha256(url) + ".json")
            val kept = withContext(Dispatchers.IO) { if (file.exists()) read(file.readText()) else null }
            state = kept?.let { Community.Shown(it) } ?: Community.Loading
            state = when (val result = fetcher.fetch(url, maxBytes = GalleryIndex.MAX_BYTES)) {
                is FetchResult.Failure ->
                    if (kept != null) Community.Shown(kept, "Could not refresh, so this is the list from your last visit.")
                    else Community.Failed("Could not load the gallery. ${result.message}")
                is FetchResult.Success -> withContext(Dispatchers.IO) {
                    val text = result.body.decodeToString()
                    val items = read(text)
                    if (items == null) Community.Failed("There is no widget gallery at that address.")
                    else Community.Shown(items).also { keep(file, text) }
                }
            }
        }
    }

    private fun read(text: String): List<GalleryItem>? =
        GalleryIndex.parse(text)?.map { GalleryItem(null, it.template, it.json, it.author) }

    /** Only one gallery is kept. A full disk is no reason to hide what was just downloaded. */
    private fun keep(file: File, text: String) {
        try {
            directory.deleteRecursively()
            directory.mkdirs()
            file.writeText(text)
        } catch (_: IOException) {
            file.delete()
        }
    }
}

@Composable
fun CommunityScreen(
    onBack: () -> Unit,
    onPick: (GalleryItem) -> Unit,
    onSettings: () -> Unit,
    model: CommunityViewModel = viewModel {
        CommunityViewModel(app.graph.settings, app.graph.fetcher, File(app.cacheDir, "gallery"))
    },
) {
    val url by model.url.collectAsStateWithLifecycle()
    LaunchedEffect(url) { model.open() }
    Page(
        title = "Community gallery",
        onBack = onBack,
        actions = { if (model.state is Community.Shown) TextButton(onClick = model::load) { Text("Refresh") } },
    ) { padding ->
        when (val state = model.state) {
            Community.Loading -> Centered(padding) {
                CircularProgressIndicator(Modifier.semantics { contentDescription = "Loading" })
            }
            Community.NoAddress -> Centered(padding) {
                Hint("A gallery is a list of widgets that other people made. Add the address of one in settings to see it here.", textAlign = TextAlign.Center)
                Button(onClick = onSettings) { Text("Open settings") }
            }
            is Community.Failed -> Centered(padding) {
                Hint(state.message, textAlign = TextAlign.Center)
                Button(onClick = model::load) { Text("Try again") }
                TextButton(onClick = onSettings) { Text("Change the address") }
            }
            is Community.Shown -> GalleryGrid(
                PaddingValues(
                    start = 16.dp, end = 16.dp,
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 24.dp,
                ),
                Modifier.fillMaxSize(),
            ) {
                fullWidth {
                    Hint(
                        state.note ?: if (state.items.isEmpty()) "This gallery is empty." else "The numbers are examples. Tap a widget to look at it and make it yours.",
                        Modifier.padding(bottom = 4.dp),
                    )
                }
                items(state.items) { GalleryCell(it, onPick) }
            }
        }
    }
}

@Composable
private fun Centered(padding: PaddingValues, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(padding).padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) { content() }
    }
}
