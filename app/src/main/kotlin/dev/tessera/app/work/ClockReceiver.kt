package dev.tessera.app.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** The user changed the time or travelled, so today may be another day and midnight may be at another moment. */
class ClockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = RefreshWorker.refreshDue(context)
}
