package dev.tessera.app.widget

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.provideContent
import dev.tessera.app.graph
import dev.tessera.app.work.RefreshWorker
import kotlinx.coroutines.flow.first

class TesseraWidget : GlanceAppWidget() {
    /** Text size and the number of rows depend on the size, so each one is laid out separately. */
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val states = context.graph.repository.observePlaced(appWidgetId)
        val initial = states.first()
        provideContent {
            // Observed rather than read once: Glance keeps this running for a while after an update.
            val state by states.collectAsState(initial)
            state?.let { WidgetContent(it) } ?: EmptyWidget(appWidgetId)
        }
    }

    override suspend fun onDelete(context: Context, glanceId: GlanceId) {
        context.graph.repository.removePlacement(GlanceAppWidgetManager(context).getAppWidgetId(glanceId))
        RefreshWorker.reschedule(context)
    }
}

class TesseraWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TesseraWidget()
}

class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(glanceId)
        context.graph.repository.placement(appWidgetId)?.let { RefreshWorker.refreshNow(context, it.templateId) }
    }
}

class TurnPageAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(glanceId)
        context.graph.repository.turnPage(appWidgetId, parameters[BY] ?: 1)
        TesseraWidget().update(context, glanceId)
    }

    companion object {
        val BY = ActionParameters.Key<Int>("by")
    }
}
