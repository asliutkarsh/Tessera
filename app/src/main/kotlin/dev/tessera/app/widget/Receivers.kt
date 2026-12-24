package dev.tessera.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import dev.tessera.app.graph
import dev.tessera.app.work.RefreshWorker
import dev.tessera.core.motion.Tap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** What the launcher tells about widgets on the home screen. */
open class TesseraWidgetReceiver : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) =
        work { appWidgetIds.forEach { context.graph.home.update(it) } }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, appWidgetId: Int, options: Bundle) =
        work { context.graph.home.update(appWidgetId) }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) = work {
        context.graph.store.removePlaces(appWidgetIds.asList())
        RefreshWorker.reschedule(context)
    }
}

class SmallWidgetReceiver : TesseraWidgetReceiver()

class LargeWidgetReceiver : TesseraWidgetReceiver()

/** A tap on part of a widget. What to do is in the address, because Android takes intents with the same address for one and the same. */
class TapReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val address = intent.data ?: return
        val widgetId = address.host ?: return
        when (address.getQueryParameter("do")) {
            "refresh" -> RefreshWorker.refreshNow(context, widgetId)
            "count" -> work {
                val counter = address.getQueryParameter("counter").orEmpty()
                val before = context.graph.store.count(widgetId, counter, address.getQueryParameter("amount")?.toDoubleOrNull())
                if (before != null) context.graph.home.updateAll(widgetId, mapOf(counter to before))
            }
        }
    }

    companion object {
        /** Null for something that is not done here. */
        fun intent(context: Context, widgetId: String, tap: Tap): PendingIntent? {
            val address = Uri.Builder().scheme("tap").authority(widgetId)
            when (tap) {
                is Tap.Add -> address.appendQueryParameter("do", "count").appendQueryParameter("counter", tap.counter).appendQueryParameter("amount", "${tap.amount}")
                is Tap.Reset -> address.appendQueryParameter("do", "count").appendQueryParameter("counter", tap.counter)
                is Tap.Refresh -> address.appendQueryParameter("do", "refresh")
                is Tap.Open -> return null
            }
            val intent = Intent(context, TapReceiver::class.java).setData(address.build()).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        }
    }
}

/** Keeps the app alive until [block] is done. */
internal fun BroadcastReceiver.work(block: suspend () -> Unit) {
    val pending = goAsync()
    CoroutineScope(Dispatchers.Default).launch {
        try {
            block()
        } finally {
            // There is none when a test calls the receiver itself.
            pending?.finish()
        }
    }
}
