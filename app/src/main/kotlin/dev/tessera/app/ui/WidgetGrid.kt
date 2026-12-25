package dev.tessera.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tessera.app.R
import dev.tessera.app.data.SavedWidget
import dev.tessera.app.data.motionOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withContext

/** A widget to pick. [id] is null for one that comes with the app, and only [read] tells what it looks like. */
class GridItem(val key: String, val id: String?, val readyMade: String?, val name: String, val width: Float, val height: Float, val json: String?, val isStack: Boolean = false, val by: String? = null, private val read: suspend () -> String? = { json }) {
    val isSmall = width < 250

    suspend fun json(): String? = json ?: withContext(Dispatchers.IO) { read() }
}

fun SavedWidget.toGridItem(): GridItem {
    val motion = motionOf(json)
    return GridItem(id, id, null, motion?.name.orEmpty(), motion?.width ?: 170f, motion?.height ?: 170f, json, isStack = motion?.cards.orEmpty().isNotEmpty())
}

/** What the user looks for among the widgets that come with the app. */
class Shelf(private val gallery: Gallery, private val hasStacks: Boolean, theme: String? = null, search: String? = null) {
    /** Whatever is looked for. */
    var all = emptyList<GridItem>()
        private set

    /** Null for all of them. */
    var theme by mutableStateOf(theme)

    /** Null while there is nothing to type into. */
    var search by mutableStateOf(search)
    var items by mutableStateOf<List<GridItem>?>(null)
        private set
    var themes by mutableStateOf(emptyList<String>())
        private set

    suspend fun follow() {
        val all = withContext(Dispatchers.IO) { gallery.all.filter { hasStacks || !it.isStack }.map { GridItem("ready-${it.id}", null, it.id, it.name, it.width.toFloat(), it.height.toFloat(), null) { gallery.json(it.id) } to it } }
        this.all = all.map { it.first }
        themes = gallery.themes.filter { theme -> all.any { (_, widget) -> theme in widget.themes } }
        snapshotFlow { theme to search?.trim().orEmpty() }.collect { (theme, search) ->
            items = all.filter { (_, widget) -> (theme == null || theme in widget.themes) && (search.isEmpty() || widget.matches(search)) }
                .sortedByDescending { (_, widget) -> widget.isCalled(search) }.map { it.first }
        }
    }
}

@Composable
fun rememberShelf(gallery: Gallery, hasStacks: Boolean = true): Shelf {
    val shelf = rememberSaveable(saver = Saver({ listOf(it.theme, it.search) }, { (theme, search) -> Shelf(gallery, hasStacks, theme, search) })) { Shelf(gallery, hasStacks) }
    LaunchedEffect(shelf) { shelf.follow() }
    return shelf
}

/** Rows of moving widgets, as wide as they are on the home screen or half as wide. [isReady] says whether all of them are there. */
@Composable
fun WidgetGrid(modifier: Modifier = Modifier, contentPadding: PaddingValues, state: LazyGridState = rememberLazyGridState(), isReady: Boolean = true, content: LazyGridScope.() -> Unit) {
    // Back from a widget, it was scrolled to a place that is not there yet. Shown now, it would forget that and begin at the top.
    val waits = remember(state) { state.firstVisibleItemIndex > 0 }
    if (isReady || !waits) LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        state = state,
        modifier = modifier,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        content = content,
    )
}

fun LazyGridScope.wide(key: String, content: @Composable () -> Unit) = item(key, span = { GridItemSpan(maxLineSpan) }, contentType = key) { content() }

/** [picked] are the keys of those that were picked, in that order. */
fun LazyGridScope.widgets(title: String, list: List<GridItem>, picked: List<String> = emptyList(), onPick: (GridItem) -> Unit) {
    if (list.isEmpty()) return
    wide("title-$title") { SectionTitle(title, Modifier.padding(top = 12.dp)) }
    widgets(list, picked, onPick)
}

/** The widgets that come with the app. What is above them stays in reach while they are scrolled through. */
fun LazyGridScope.shelf(title: String, shelf: Shelf, state: LazyGridState, picked: List<String> = emptyList(), onPick: (GridItem) -> Unit) {
    val items = shelf.items ?: return
    stickyHeader(SHELF, SHELF) { ShelfHeader(title, shelf, state) }
    if (items.isEmpty()) wide("nothing") { Hint("There is no such widget yet. Describe it, and an AI draws it for you.", Modifier.padding(vertical = 24.dp)) }
    widgets(items, picked, onPick)
}

private const val SHELF = "shelf"

@Composable
private fun ShelfHeader(title: String, shelf: Shelf, state: LazyGridState) {
    // Others are there now, so begin at the first of them, but do not move what the user sees otherwise. The keyboard would cover what
    // is found, and maybe the field too, so for a search it goes to the top.
    LaunchedEffect(shelf, state) {
        snapshotFlow { shelf.theme to shelf.search?.trim() }.drop(1).collect { (_, search) ->
            val header = state.layoutInfo.visibleItemsInfo.find { it.key == SHELF } ?: return@collect
            if (search != null || state.firstVisibleItemIndex > header.index) state.scrollToItem(header.index)
        }
    }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(top = 4.dp)) {
        val search = shelf.search
        if (search == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(title, Modifier.weight(1f))
                IconButton(onClick = { shelf.search = "" }) { Icon(painterResource(R.drawable.ic_search), contentDescription = "Search") }
            }
        } else {
            SearchField(search, onChange = { shelf.search = it }, onClose = { shelf.search = null })
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf(null) + shelf.themes).forEach { theme ->
                FilterChip(selected = shelf.theme == theme, onClick = { shelf.theme = theme }, label = { Text(theme ?: "All") }, shape = CircleShape)
            }
        }
    }
}

@Composable
fun SearchField(search: String, onChange: (String) -> Unit, onClose: () -> Unit) {
    val field = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    // The field keeps its text itself. With a text that comes back to it from outside, letters got lost while what was found was being drawn.
    val typed = rememberTextFieldState(search)
    val change by rememberUpdatedState(onChange)
    LaunchedEffect(typed) { snapshotFlow { typed.text.toString() }.drop(1).collect { change(it) } }
    // Not when it comes back into view with something in it.
    LaunchedEffect(Unit) { if (search.isEmpty()) field.requestFocus() }
    TextField(
        state = typed,
        placeholder = { Text("Owl, rain, birthday") },
        lineLimits = TextFieldLineLimits.SingleLine,
        shape = CircleShape,
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = { IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_close), contentDescription = "Close the search") } },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
        onKeyboardAction = { focus.clearFocus() },
        colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
        modifier = Modifier.fillMaxWidth().focusRequester(field).semantics { contentDescription = "Search widgets" },
    )
}

fun LazyGridScope.widgets(list: List<GridItem>, picked: List<String> = emptyList(), onPick: (GridItem) -> Unit) {
    items(list, { it.key }, span = { GridItemSpan(if (it.isSmall) 1 else maxLineSpan) }, contentType = { "widget" }) { item ->
        val json by produceState(item.json, item) { value = item.json() }
        val place = picked.indexOf(item.key)
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button) { onPick(item) }.semantics(mergeDescendants = true) { if (place >= 0) selected = true },
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // It has its place before it is there, so that nothing moves while scrolling.
            val waiting = if (json == null) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent
            Box(Modifier.fillMaxWidth().aspectRatio(item.width / item.height).background(waiting, RoundedCornerShape(24.dp))) {
                json?.let { LiveWidget(it, item.id, Modifier.fillMaxWidth(), isForeign = item.by != null) }
                if (place >= 0) {
                    Box(Modifier.matchParentSize().border(4.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(24.dp)))
                    Box(Modifier.align(Alignment.TopEnd).padding(12.dp).size(28.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                        Text("${place + 1}", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            Column(Modifier.padding(horizontal = 8.dp).padding(bottom = 6.dp)) {
                Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                item.by?.let { Hint("by $it") }
            }
        }
    }
}
