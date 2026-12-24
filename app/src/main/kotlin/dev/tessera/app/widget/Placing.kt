package dev.tessera.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.RemoteViews
import androidx.glance.appwidget.GlanceAppWidgetManager
import dev.tessera.app.graph
import dev.tessera.app.work.RefreshWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Connects a widget on the home screen to a template, and shows it. */
suspend fun placeWidget(context: Context, appWidgetId: Int, templateId: String) {
    context.graph.repository.place(appWidgetId, templateId)
    TesseraWidget().update(context, GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId))
    RefreshWorker.refreshNow(context, templateId)
    RefreshWorker.reschedule(context)
}

/** Asks the launcher to add a widget. Returns false when the launcher does not support that. */
fun requestPin(context: Context, templateId: String, preview: RemoteViews?): Boolean {
    val manager = AppWidgetManager.getInstance(context)
    if (!manager.isRequestPinAppWidgetSupported) return false
    val onPinned = Intent(context, PinnedReceiver::class.java)
        // PendingIntents that differ only in their extras are the same one, so the id goes in the address.
        .setData(Uri.fromParts("template", templateId, null))
    // The launcher adds the new widget's id to this, so it has to be mutable.
    val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
    return manager.requestPinAppWidget(
        ComponentName(context, TesseraWidgetReceiver::class.java),
        Bundle().apply { preview?.let { putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, it) } },
        PendingIntent.getBroadcast(context, 0, onPinned, PendingIntent.FLAG_UPDATE_CURRENT or mutable),
    )
}

/** Called by the launcher once a widget from [requestPin] is on the home screen. */
class PinnedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val templateId = intent.data?.schemeSpecificPart ?: return
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                placeWidget(context.applicationContext, appWidgetId, templateId)
            } finally {
                pending.finish()
            }
        }
    }
}
