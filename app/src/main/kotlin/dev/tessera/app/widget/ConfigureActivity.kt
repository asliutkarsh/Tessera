package dev.tessera.app.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dev.tessera.app.graph
import dev.tessera.app.ui.Gallery
import dev.tessera.app.ui.GalleryItem
import dev.tessera.app.ui.TesseraTheme
import dev.tessera.app.ui.loadPresets
import dev.tessera.app.ui.toGalleryItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Opened by the launcher, or by tapping a widget that has no template yet. */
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
                val items = remember {
                    graph.repository.templates.map { list -> list.mapNotNull { it.toGalleryItem() } }.flowOn(Dispatchers.Default)
                }
                val saved by items.collectAsStateWithLifecycle(emptyList())
                val presets by produceState(emptyList<GalleryItem>()) {
                    value = withContext(Dispatchers.IO) { loadPresets(this@ConfigureActivity) }
                }
                Scaffold(topBar = { TopAppBar(title = { Text(getString(dev.tessera.app.R.string.configure_label)) }) }) { padding ->
                    Gallery(
                        saved = saved,
                        presets = presets,
                        onPick = { item -> choose(item, appWidgetId, result) },
                        contentPadding = PaddingValues(
                            start = 16.dp, end = 16.dp,
                            top = padding.calculateTopPadding() + 8.dp,
                            bottom = padding.calculateBottomPadding() + 16.dp,
                        ),
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    private var hasChosen = false

    private fun choose(item: GalleryItem, appWidgetId: Int, result: Intent) {
        if (hasChosen) return
        hasChosen = true
        lifecycleScope.launch {
            val templateId = item.id ?: graph.repository.save(null, item.json)
            placeWidget(applicationContext, appWidgetId, templateId)
            setResult(Activity.RESULT_OK, result)
            finish()
        }
    }

    companion object {
        fun intent(context: Context, appWidgetId: Int): Intent = Intent(context, ConfigureActivity::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
