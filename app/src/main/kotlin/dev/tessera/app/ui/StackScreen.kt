package dev.tessera.app.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tessera.core.motion.Motion

/** Picks widgets that share one place on the home screen. */
@Composable
fun StackScreen(model: MakerModel, onBack: () -> Unit, onStack: (List<GridItem>) -> Unit) {
    val widgets by model.widgets.collectAsStateWithLifecycle()
    val saved = remember(widgets) { widgets.orEmpty().map { it.toGridItem() }.filter { !it.isStack } }
    val shelf = rememberShelf(model.gallery, hasStacks = false)
    val state = rememberLazyGridState()
    var picked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val onPick = { item: GridItem -> picked = if (item.key in picked) picked - item.key else if (picked.size < Motion.MAX_CARDS) picked + item.key else picked }
    Page(
        title = "Make a stack",
        onBack = onBack,
        bottomBar = {
            Button(
                onClick = { onStack(picked.mapNotNull { key -> saved.find { it.key == key } ?: shelf.all.find { it.key == key } }) },
                enabled = picked.size > 1,
                modifier = Modifier.navigationBarsPadding().fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).heightIn(min = 52.dp),
                shape = CircleShape,
            ) { Text(if (picked.size > 1) "Stack these ${picked.size}" else "Pick at least two") }
        },
    ) { padding ->
        WidgetGrid(Modifier.fillMaxSize().padding(padding), PaddingValues(horizontal = 20.dp, vertical = 8.dp), state, isReady = widgets != null && shelf.items != null) {
            wide("how") { Hint("They share one place on your home screen, and a tap at the edge turns to the next one. The first one you pick decides on the shape.") }
            widgets("Yours", saved, picked, onPick)
            shelf("Ready to use", shelf, state, picked, onPick)
        }
    }
}
