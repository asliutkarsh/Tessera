package dev.tessera.app.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dev.tessera.core.CalendarSource
import dev.tessera.core.Source
import dev.tessera.core.StepsSource
import dev.tessera.core.TimerSource

object Access {
    /** Android permissions that [sources] need on this version of Android and that are not given yet. */
    fun missing(context: Context, sources: Collection<Source>): List<String> = buildList {
        if (sources.any { it is CalendarSource }) add(Manifest.permission.READ_CALENDAR)
        if (sources.any { it is StepsSource } && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(Manifest.permission.ACTIVITY_RECOGNITION)
        // Nothing is missing in a widget without this one, but nobody hears of the end of its timer.
        if (sources.any { it is TimerSource && it.seconds != null } && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    }.filterNot { context.isAllowed(it) }
}

internal fun Context.isAllowed(permission: String): Boolean =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
