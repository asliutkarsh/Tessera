package dev.tessera.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tessera.app.data.SavedWidget
import dev.tessera.app.data.motionOf

/** A widget to pick. [id] is null for one that comes with the app. */
class GridItem(val key: String, val id: String?, val readyMade: String?, val json: String) {
    private val motion = motionOf(json)
    val name = motion?.name.orEmpty()
    val isSmall = motion == null || motion.width < 250
}

fun SavedWidget.toGridItem() = GridItem(id, id, null, json)

fun readyMadeItems(all: Map<String, String>) = all.map { (name, json) -> GridItem("ready-$name", null, name, json) }

/** Rows of moving widgets, as wide as they are on the home screen or half as wide. */
@Composable
fun WidgetGrid(modifier: Modifier = Modifier, contentPadding: PaddingValues, content: LazyGridScope.() -> Unit) = LazyVerticalGrid(
    columns = GridCells.Fixed(2),
    modifier = modifier,
    contentPadding = contentPadding,
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalArrangement = Arrangement.spacedBy(20.dp),
    content = content,
)

fun LazyGridScope.wide(key: String, content: @Composable () -> Unit) = item(key, span = { GridItemSpan(maxLineSpan) }, contentType = key) { content() }

fun LazyGridScope.widgets(title: String, list: List<GridItem>, onPick: (GridItem) -> Unit) {
    if (list.isEmpty()) return
    wide("title-$title") { SectionTitle(title, Modifier.padding(top = 12.dp)) }
    items(list, { it.key }, span = { GridItemSpan(if (it.isSmall) 1 else maxLineSpan) }, contentType = { "widget" }) { item ->
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button) { onPick(item) }.semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box { LiveWidget(item.json, item.id, Modifier.fillMaxWidth()) }
            Text(item.name, Modifier.padding(horizontal = 8.dp).padding(bottom = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
