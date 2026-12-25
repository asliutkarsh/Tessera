package dev.tessera.app.widget

import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.os.Build
import dev.tessera.core.CalendarSource
import dev.tessera.core.ContactsSource
import dev.tessera.core.HeartSource
import dev.tessera.core.ListSource
import dev.tessera.core.PhotosSource
import dev.tessera.core.SleepSource
import dev.tessera.core.Source
import dev.tessera.core.TextSource
import dev.tessera.core.WorkoutsSource

/** Android can show widgets beside the lock screen, where anybody who holds the phone sees them. */
object LockScreen {
    /**
     * Phones have this since the second release of Android 16, if their maker built it in. Only a setting of the system
     * that has no public name says so.
     */
    @SuppressLint("DiscouragedApi")
    fun isOffered(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA || Build.VERSION.SDK_INT_FULL < Build.VERSION_CODES_FULL.BAKLAVA_1) return false
        val setting = context.resources.getIdentifier("config_glanceableHubEnabled", "bool", "android")
        return setting != 0 && context.resources.getBoolean(setting)
    }

    fun holds(context: Context, appWidgetId: Int): Boolean {
        val place = AppWidgetManager.getInstance(context).getAppWidgetOptions(appWidgetId).getInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY)
        return place and AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD != 0
    }

    /** What others would get to see of somebody's life, in words. */
    fun reveals(sources: Collection<Source>): List<String> = sources.mapNotNull { source ->
        when (source) {
            is CalendarSource -> "your calendar"
            is ContactsSource -> "the people you picked"
            is TextSource, is ListSource -> "what you wrote"
            is PhotosSource -> "your photos"
            is SleepSource -> "your sleep"
            is HeartSource -> "your pulse"
            is WorkoutsSource -> "your sport"
            else -> null
        }
    }.distinct()
}
