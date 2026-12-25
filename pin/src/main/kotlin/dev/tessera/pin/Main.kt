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
        val called = intent.getStringExtra("mode") == "called"
        window.decorView.postDelayed({
            val back = if (called) PendingIntent.getBroadcast(this, 0, Intent(this, Pinned::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE) else null
            Log.i("PIN", "asked " + AppWidgetManager.getInstance(this).requestPinAppWidget(ComponentName(this, Plain::class.java), null, back))
        }, 1500)
    }
}
