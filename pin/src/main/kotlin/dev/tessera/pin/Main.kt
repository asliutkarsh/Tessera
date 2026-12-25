package dev.tessera.pin

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.RemoteViews
import android.widget.TextView

class Plain : AppWidgetProvider()

class Big : AppWidgetProvider()

class Switched : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Unit
}

/** What WorkManager does with its receiver when there is work, and when there is none any more. */
fun switch(context: Context, on: Boolean) {
    val state = if (on) android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED else android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    context.packageManager.setComponentEnabledSetting(ComponentName(context, Switched::class.java), state, android.content.pm.PackageManager.DONT_KILL_APP)
    Log.i("PIN", "switched $on")
}

class Pinned : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
        Log.i("PIN", "pinned $id")
        AppWidgetManager.getInstance(context).updateAppWidget(id, RemoteViews(context.packageName, R.layout.plain).apply { setTextViewText(android.R.id.text1, "Pinned $id") })
    }
}

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = "Test app"; textSize = 40f; setPadding(80, 400, 0, 0) })
        val mode = intent.getStringExtra("trial").orEmpty()
        val called = mode == "called"
        if ("switch" in mode) {
            switch(this, true)
            window.decorView.postDelayed({ switch(this, false) }, 800)
        }
        window.decorView.postDelayed({
            val back = if (called) PendingIntent.getBroadcast(this, 0, Intent(this, Pinned::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE) else null
            Log.i("PIN", "asked " + AppWidgetManager.getInstance(this).requestPinAppWidget(ComponentName(this, if ("big" in mode) Big::class.java else Plain::class.java), null, back))
        }, 1500)
    }
}
