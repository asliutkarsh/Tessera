package dev.tessera.app

import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.compose
import androidx.lifecycle.SavedStateHandle
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import dev.tessera.app.ui.AppViewModel
import dev.tessera.app.ui.textToImport
import dev.tessera.app.widget.TesseraWidget
import dev.tessera.app.widget.TesseraWidgetReceiver
import dev.tessera.app.work.RefreshWorker
import dev.tessera.core.ImportLink
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** From choosing a template to what the launcher receives, on the oldest and newest Android versions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 30, 36])
class PlacingTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val repository = app.graph.repository
    private val deck = """{ "name": "D", "sources": { "d": { "type": "device" } }, "layout": { "type": "deck", "cards": [
        { "type": "text", "text": "one", "tap": "https://example.com" }, { "type": "text", "text": "two" } ] } }"""

    @Before fun startWorkManager() = WorkManagerTestInitHelper.initializeTestWorkManager(app)

    private suspend fun widgetViews(appWidgetId: Int, size: DpSize = DpSize(340.dp, 160.dp)): List<View> {
        val id = GlanceAppWidgetManager(app).getGlanceIdBy(appWidgetId)
        val root = TesseraWidget().compose(app, id, size = size).apply(app, FrameLayout(app))
        fun all(view: View): List<View> =
            listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()
        return all(root)
    }

    private fun List<View>.hasText(text: String) = any { it is TextView && it.text.toString() == text }

    private fun newWidget(id: Int = 7): Int = id.also {
        val provider = AppWidgetProviderInfo().apply { provider = ComponentName(app, TesseraWidgetReceiver::class.java) }
        shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(id, provider)
    }

    @Test fun aNewWidgetAsksForATemplateThenShowsIt() = runBlocking {
        val appWidgetId = newWidget()
        val empty = widgetViews(appWidgetId)
        assertTrue(empty.hasText("Tap to choose a widget"))
        assertTrue(empty.any { it.hasOnClickListeners() })

        repository.place(appWidgetId, repository.save(null, deck))
        val first = widgetViews(appWidgetId)
        assertTrue(first.hasText("one"))
        assertEquals("The card and both arrows", 3, first.count { it.hasOnClickListeners() })

        repository.turnPage(appWidgetId, 1)
        assertTrue(widgetViews(appWidgetId).hasText("two"))
        assertEquals("One row has only the card", 1, widgetViews(appWidgetId, DpSize(340.dp, 60.dp)).count { it.hasOnClickListeners() })
    }

    @Test fun `quick taps on a button all count, in every widget that shows the counter`() = runBlocking {
        val template = repository.save(null, """{ "name": "Water", "sources": { "w": { "type": "counter", "id": "water", "goal": 8 } },
            "layout": { "type": "metric", "label": "Water", "value": "{{ $.value }}", "buttons": [{ "label": "+1", "tap": "add:w" }, { "label": "Reset", "tap": "reset:w" }] } }""")
        listOf(newWidget(7), newWidget(8)).forEach { repository.place(it, template) }
        suspend fun awaitValue(expected: String) = withTimeout(20_000) {
            listOf(7, 8).forEach { id ->
                while (!widgetViews(id).hasText(expected)) {
                    shadowOf(Looper.getMainLooper()).idle()
                    delay(50)
                }
            }
        }
        awaitValue("0")
        val views = widgetViews(7)
        repeat(9) { views.tap("+1") }
        awaitValue("9")
        views.tap("Reset")
        awaitValue("0")
    }

    private fun List<View>.tap(label: String) {
        val text = first { it is TextView && it.text.toString() == label }
        generateSequence(text) { it.parent as? View }.first { it.hasOnClickListeners() }.performClick()
    }

    @Test fun refreshingIsScheduledOnlyWhileSomethingNeedsIt() = runBlocking {
        fun scheduled() = WorkManager.getInstance(app).getWorkInfosForUniqueWork("refresh").get().any { !it.state.isFinished }
        val id = repository.save(null, deck)
        RefreshWorker.reschedule(app)
        assertFalse("Saved but not placed", scheduled())
        repository.place(7, id)
        RefreshWorker.reschedule(app)
        assertTrue(scheduled())
        repository.removePlacement(7)
        RefreshWorker.reschedule(app)
        assertFalse(scheduled())
    }

    @Test fun linksOnlyFillInTheImportDialog() {
        val template = """{ "name": "From a friend", "layout": { "type": "text", "text": "Hello" } }"""
        fun view(link: String) = Intent(Intent.ACTION_VIEW, Uri.parse(link)).textToImport()
        assertEquals(template, view(ImportLink.create(template)))
        assertEquals("https://example.com/w.json", view("tessera://import?url=https%3A%2F%2Fexample.com%2Fw.json"))
        assertNull(view("tessera://import?url=file%3A%2F%2F%2Fdata"))

        val model = AppViewModel(app, SavedStateHandle())
        model.importText = template
        assertNull(model.draft)
        model.import(template)
        assertEquals(template, model.draft!!.json)
        assertNull("The dialog closes", model.importText)
        assertNull("Nothing is saved yet", model.draft!!.savedId)

        val state = SavedStateHandle()
        AppViewModel(app, state).run {
            import(template)
            edit("x".repeat(500_000))
        }
        assertEquals("Oversized text is left out of the saved state", template, state.get<String>("json"))
    }
}
