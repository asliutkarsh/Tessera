package dev.tessera.app.widget

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import dev.tessera.app.R
import dev.tessera.app.data.isAllowed
import dev.tessera.app.graph
import dev.tessera.app.ui.MainActivity
import dev.tessera.app.work.RefreshWorker
import dev.tessera.core.DeviceSource
import dev.tessera.core.MusicSource
import dev.tessera.core.motion.Control
import dev.tessera.core.motion.Tap
import dev.tessera.core.motion.readTaps
import dev.tessera.core.motion.writeTaps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
        val widgetId = intent.data?.host ?: return
        val taps = intent.data?.getQueryParameter(TAPS)?.let(::readTaps).orEmpty()
        work {
            val refused = perform(context.applicationContext, widgetId, taps) ?: return@work
            withContext(Dispatchers.Main) { Toast.makeText(context.applicationContext, refused, Toast.LENGTH_LONG).show() }
        }
    }

    companion object {
        private const val TAPS = "do"

        fun intent(context: Context, widgetId: String, taps: List<Tap>): PendingIntent {
            val address = Uri.Builder().scheme("tap").authority(widgetId).appendQueryParameter(TAPS, writeTaps(taps)).build()
            val intent = Intent(context, TapReceiver::class.java).setData(address).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        }
    }
}

/** Does everything that [taps] ask for and that opens nothing. Returns what to tell the user if some of it is not possible. */
suspend fun perform(context: Context, widgetId: String, taps: List<Tap>): String? {
    val graph = context.graph
    val before = graph.store.act(widgetId, taps)
    if (before.isNotEmpty()) graph.home.updateAll(widgetId, before)
    if (taps.any { it is Tap.Timer }) TimerReceiver.schedule(context, widgetId)
    if (Tap.Refresh in taps) RefreshWorker.refreshNow(context, widgetId)
    val controls = taps.filterIsInstance<Tap.Switch>()
    if (controls.isEmpty()) return null
    val refused = controls.mapNotNull { graph.controls.switch(it.control) }.firstOrNull()
    // Other widgets may show the same.
    val changed = listOfNotNull(DeviceSource, MusicSource.takeIf { controls.any { it.control in listOf(Control.PLAY, Control.NEXT, Control.PREVIOUS) } })
    graph.store.refresh(changed, force = true)
    graph.store.placed { it in changed }.forEach { graph.home.updateAll(it) }
    return refused
}

/** The moment at which a timer has run out. */
class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val (widgetId, timer) = intent.data?.run { (host ?: return) to schemeSpecificPart.substringAfter("$host/") } ?: return
        work {
            val app = context.applicationContext
            app.graph.home.updateAll(widgetId, mapOf(timer to 0.0))
            app.graph.store.get(widgetId)?.let { notify(app, it.name, widgetId) }
        }
    }

    private fun notify(context: Context, name: String, widgetId: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !context.isAllowed(Manifest.permission.POST_NOTIFICATIONS)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.timers), NotificationManager.IMPORTANCE_HIGH))
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_timer)
            .setContentTitle(name)
            .setContentText(context.getString(R.string.timer_over))
            .setCategory(Notification.CATEGORY_ALARM)
            .setContentIntent(MainActivity.open(context, widgetId))
            .setAutoCancel(true)
            .build()
        manager.notify(widgetId, 0, notification)
    }

    companion object {
        private const val CHANNEL = "timers"

        /** Sets an alarm for each timer that runs, and takes back those of the others. */
        suspend fun schedule(context: Context, widgetId: String) {
            val alarms = context.getSystemService(AlarmManager::class.java)
            val ends = context.graph.store.timerEnds(widgetId)
            ends.forEach { (timer, end) ->
                val address = Uri.parse("timer://$widgetId/$timer")
                val intent = PendingIntent.getBroadcast(context, 0, Intent(context, TimerReceiver::class.java).setData(address), PendingIntent.FLAG_IMMUTABLE)
                if (end == null || end <= System.currentTimeMillis()) alarms.cancel(intent) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, intent)
            }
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
