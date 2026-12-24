package dev.tessera.app.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.tessera.app.R
import dev.tessera.app.ui.MainActivity
import dev.tessera.core.AlertCheck

class AlertNotifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    val isAllowed: Boolean get() = manager.areNotificationsEnabled()

    /** Replaces the last notification of the same alert. */
    fun show(alert: AlertCheck) {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.alerts_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_alert)
            .setContentTitle(alert.title)
            .setContentText(alert.message)
            .setStyle(Notification.BigTextStyle().bigText(alert.message))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager.notify(alert.key, 0, notification)
    }

    private companion object {
        const val CHANNEL = "alerts"
    }
}
