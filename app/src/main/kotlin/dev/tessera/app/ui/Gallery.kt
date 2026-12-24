package dev.tessera.app.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tessera.app.data.SavedTemplate
import dev.tessera.app.graph
import dev.tessera.core.ParseResult
import dev.tessera.core.TemplateParser
import dev.tessera.core.WidgetTemplate
import androidx.compose.ui.platform.LocalContext

/** A widget to pick from: one the user saved, or a bundled preset when [id] is null. */
data class GalleryItem(val id: String?, val template: WidgetTemplate, val json: String)

fun SavedTemplate.toGalleryItem(): GalleryItem? =
    (TemplateParser.parse(json) as? ParseResult.Valid)?.let { GalleryItem(id, it.template, json) }

fun loadPresets(context: Context): List<GalleryItem> =
    context.assets.list("presets").orEmpty().sorted().mapNotNull { name ->
        val json = context.assets.open("presets/$name").bufferedReader().use { it.readText() }
        (TemplateParser.parse(json) as? ParseResult.Valid)?.let { GalleryItem(null, it.template, json) }
    }

@Composable
fun Gallery(
    saved: List<GalleryItem>,
    presets: List<GalleryItem>,
    onPick: (GalleryItem) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(160.dp),
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        modifier = modifier,
    ) {
        if (saved.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Your widgets") }
            items(saved, key = { it.id!! }) { GalleryCell(it, onPick) }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Presets") }
        items(presets, key = { "preset-" + it.template.name }) { GalleryCell(it, onPick) }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun GalleryCell(item: GalleryItem, onPick: (GalleryItem) -> Unit) {
    val repository = LocalContext.current.graph.repository
    val states = remember(item) { repository.observe(item.template, useSamples = item.id == null) }
    val state by states.collectAsStateWithLifecycle(null)
    Column(Modifier.clickable(role = Role.Button, onClickLabel = "Open") { onPick(item) }) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(150.dp)) {
            val size = DpSize(maxWidth, maxHeight)
            // The name below already says what this is, so a screen reader can skip the picture.
            Box(Modifier.clearAndSetSemantics {}) {
                state?.let { WidgetPreview(it, size) }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(item.template.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        item.template.description?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
