package dev.tessera.app.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.tessera.app.R
import dev.tessera.app.graph
import dev.tessera.app.ui.AccessAsker
import dev.tessera.app.ui.AccessPrompt
import dev.tessera.app.ui.Gallery
import dev.tessera.app.ui.GridItem
import dev.tessera.app.ui.LockScreenNotice
import dev.tessera.app.ui.TesseraTheme
import dev.tessera.app.ui.WidgetGrid
import dev.tessera.app.ui.app
import dev.tessera.app.ui.rememberShelf
import dev.tessera.app.ui.shelf
import dev.tessera.app.ui.toGridItem
import dev.tessera.app.ui.widgets
import dev.tessera.app.data.motionOf
import kotlinx.coroutines.launch

/** Opened by the launcher or the lock screen, or by tapping a place there that has no widget yet. */
@OptIn(ExperimentalMaterial3Api::class)
class ConfigureActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        // Backing out has to count as cancelled, or the launcher keeps an empty widget.
        setResult(Activity.RESULT_CANCELED, result)
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()

        enableEdgeToEdge()
        setContent {
            TesseraTheme {
                val saved by graph.store.widgets.collectAsStateWithLifecycle(null)
                val mine = remember(saved) { saved?.map { it.toGridItem() } }
                val shelf = rememberShelf(remember { Gallery(this) })
                val state = rememberLazyGridState()
                // These stay when the phone is turned while Android asks for a permission.
                val asker = viewModel { AccessAsker(app) {} }
                val choice = viewModel { Choice() }
                AccessPrompt(asker)
                choice.allowed?.let { LaunchedEffect(it) { choose(it.id, it.json, appWidgetId, result) } }
                // Chosen for the lock screen, but not confirmed yet.
                fun place(it: Picked) = asker.ask(it.sources, explain = true) { choice.allowed = it }
                choice.picked?.let {
                    LockScreenNotice(LockScreen.reveals(it.sources), onPlace = { choice.picked = null; place(it) }, onCancel = { choice.picked = null })
                }
                val onPick = { item: GridItem ->
                    lifecycleScope.launch {
                        val pick = Picked(item.id, item.json() ?: return@launch)
                        if (LockScreen.holds(applicationContext, appWidgetId) && LockScreen.reveals(pick.sources).isNotEmpty()) choice.picked = pick else place(pick)
                    }
                    Unit
                }
                Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.configure_label)) }) }) { padding ->
                    // Not before it is known what comes first, or the list would begin below that.
                    if (mine != null) WidgetGrid(
                        Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).consumeWindowInsets(padding).imePadding(),
                        PaddingValues(start = 20.dp, end = 20.dp, bottom = padding.calculateBottomPadding() + 16.dp),
                        state,
                        isReady = shelf.items != null,
                    ) {
                        widgets("Yours", mine, onPick = onPick)
                        shelf("Ready to use", shelf, state, onPick = onPick)
                    }
                }
            }
        }
    }

    private class Picked(val id: String?, val json: String) {
        val sources = motionOf(json)?.sources?.values.orEmpty()
    }

    private class Choice : ViewModel() {
        var picked by mutableStateOf<Picked?>(null)
        var allowed by mutableStateOf<Picked?>(null)
    }

    private var hasChosen = false

    private fun choose(id: String?, json: String, appWidgetId: Int, result: Intent) {
        if (hasChosen) return
        hasChosen = true
        lifecycleScope.launch {
            placeWidget(applicationContext, appWidgetId, id ?: graph.store.add(json))
            setResult(Activity.RESULT_OK, result)
            finish()
        }
    }
}
