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
import dev.tessera.app.data.motionOf
import dev.tessera.app.graph
import dev.tessera.app.work.RefreshWorker
import dev.tessera.core.NetworkSource

/** Shows a saved widget at a place on the home screen. */
suspend fun placeWidget(context: Context, appWidgetId: Int, widgetId: String) {
    val store = context.graph.store
    store.place(appWidgetId, widgetId)
    // What the phone knows itself is there at once. The rest comes when it has been downloaded.
    val sources = store.get(widgetId)?.let { motionOf(it.json) }?.sources?.values.orEmpty()
    store.refresh(sources.filter { it !is NetworkSource }, force = true)
    context.graph.home.update(appWidgetId, entering = true)
    RefreshWorker.refreshNow(context, widgetId)
    RefreshWorker.reschedule(context)
}

/** Only for a trial: which part to leave out. */
var trial = "full"

/** Asks the launcher to add a widget. Returns false when the launcher does not support that. */
suspend fun requestPin(context: Context, widgetId: String): Boolean {
    val manager = AppWidgetManager.getInstance(context)
    if (!manager.isRequestPinAppWidgetSupported) return false
    val saved = context.graph.store.get(widgetId) ?: return false
    val motion = motionOf(saved.json) ?: return false
    val provider = when {
        trial == "noconfig" -> TrialWidgetReceiver::class.java
        motion.width / motion.height > 1.5f -> TesseraWidgetReceiver::class.java
        motion.width < 250 -> SmallWidgetReceiver::class.java
        else -> LargeWidgetReceiver::class.java
    }
    val onPinned = Intent(context, PinnedReceiver::class.java)
        // PendingIntents that differ only in their extras are the same one, so the id goes in the address.
        .setData(Uri.fromParts("widget", widgetId, null))
    // The launcher adds the new widget's id to this, so it has to be mutable.
    val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
    android.util.Log.i("PIN", "asked $trial")
    return manager.requestPinAppWidget(
        ComponentName(context, provider),
        Bundle().apply {
            val preview = when (trial) {
                "nopreview" -> null
                "still" -> android.widget.RemoteViews(context.packageName, dev.tessera.app.R.layout.widget_empty)
                else -> context.graph.home.preview(saved.json)
            }
            if (preview != null) putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, preview)
        },
        if (trial == "nocallback") null else PendingIntent.getBroadcast(context, 0, onPinned, PendingIntent.FLAG_UPDATE_CURRENT or mutable),
    )
}

/** Called by the launcher once a widget from [requestPin] is on the home screen. */
class PinnedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val widgetId = intent.data?.schemeSpecificPart ?: return
        android.util.Log.i("PIN", "pinned $appWidgetId")
        if (trial == "noupdate") return
        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) work { placeWidget(context.applicationContext, appWidgetId, widgetId) }
    }
}
