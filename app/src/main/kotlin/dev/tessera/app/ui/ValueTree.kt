package dev.tessera.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tessera.app.R
import dev.tessera.core.JsonNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement

/** [id] says where the row is, as not every value has an expression to tell it apart by. */
class TreeRow(val id: String, val node: JsonNode, val depth: Int, val isOpen: Boolean, val canClose: Boolean = true)

/** An open response. It belongs to its page, so that coming back finds the same branches open at the same place. */
class TreeState {
    val list = LazyListState()

    var opened by mutableStateOf(emptySet<String>())
        private set
    var rows by mutableStateOf<List<TreeRow>>(emptyList())
        private set

    private var data: JsonElement? = null
    private var root: JsonNode? = null

    fun toggle(row: TreeRow) {
        opened = if (row.isOpen) opened - row.id else opened + row.id
    }

    /** Works out the rows away from the main thread, as a response can hold many thousands of values. */
    suspend fun show(source: String, data: JsonElement) {
        val isFirst = this.data == null
        val chosen = opened
        val (root, open, rows) = withContext(Dispatchers.Default) {
            val root = root.takeIf { data == this@TreeState.data } ?: JsonNode.root(source, data)
            val open = if (isFirst) chosen + wrappers(root) else chosen
            Triple(root, open, rows(root, open))
        }
        if (isFirst) opened = open
        this.data = data
        this.root = root
        this.rows = rows
    }

    /** Many APIs wrap everything in one or two branches. Nobody should have to open those by hand. */
    private fun wrappers(root: JsonNode): Set<String> = buildSet {
        var node = root
        var id = ROOT
        while (node.children.size == 1) {
            node = node.children.single()
            id += "/0"
            add(id)
        }
    }

    /** The outermost level only gets a row when it can be used as a whole. */
    private fun rows(root: JsonNode, open: Set<String>): List<TreeRow> = buildList {
        fun addChildren(parent: JsonNode, parentId: String, depth: Int) {
            parent.children.forEachIndexed { i, node ->
                val id = "$parentId/$i"
                add(TreeRow(id, node, depth, isOpen = id in open))
                if (id in open) addChildren(node, id, depth + 1)
            }
        }
        if (root.isLeaf || root.value is JsonArray) add(TreeRow(ROOT, root, 0, isOpen = true, canClose = false))
        addChildren(root, ROOT, 0)
    }

    private companion object {
        const val ROOT = ""
    }
}

private val INDEX = Regex("""\[(\d+)]""")

/** People count from one. */
val JsonNode.name: String get() = INDEX.matchEntire(label)?.let { "Item ${it.groupValues[1].toInt() + 1}" } ?: label

fun LazyListScope.valueTree(state: TreeState, onPick: (JsonNode) -> Unit) {
    items(state.rows, key = { it.id }, contentType = { it.node.isLeaf }) { row ->
        if (row.node.isLeaf) ValueRow(row, onPick) else BranchRow(row, onToggle = state::toggle, onPick)
    }
}

/** Deep nesting must not push the values off a small screen. */
private fun Modifier.indent(depth: Int) = padding(start = (depth.coerceAtMost(6) * 14).dp)

@Composable
private fun BranchRow(row: TreeRow, onToggle: (TreeRow) -> Unit, onPick: (JsonNode) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .then(
                if (!row.canClose) Modifier
                else Modifier.clickable(role = Role.Button, onClickLabel = if (row.isOpen) "Close" else "Open") { onToggle(row) }
                    .semantics { stateDescription = if (row.isOpen) "Open" else "Closed" },
            )
            .heightIn(min = 48.dp)
            .indent(row.depth),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (row.canClose) {
            Icon(
                painterResource(R.drawable.ic_next),
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp).rotate(if (row.isOpen) 90f else 0f),
            )
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(row.node.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Text(row.node.summary, color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1)
        }
        // What is below "Every item" already stands for all of them.
        if (row.node.value is JsonArray && row.node.expression.isNotEmpty() && "[*]" !in row.node.expression) {
            TextButton(
                onClick = { onPick(row.node) },
                modifier = Modifier.semantics { contentDescription = "Use all of ${row.node.name}" },
            ) { Text("Use all") }
        }
    }
}

@Composable
private fun ValueRow(row: TreeRow, onPick: (JsonNode) -> Unit) {
    val canPick = row.node.expression.isNotEmpty()
    Row(
        Modifier.fillMaxWidth()
            .clickable(canPick, onClickLabel = "Choose where to show it", role = Role.Button) { onPick(row.node) }
            .heightIn(min = 48.dp)
            // Lines up with the names of the branches, which have an arrow in front.
            .indent(row.depth).padding(start = 24.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            row.node.name,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            row.node.summary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.5f),
        )
    }
}
