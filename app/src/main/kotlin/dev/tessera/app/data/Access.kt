package dev.tessera.app.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dev.tessera.core.CalendarSource
import dev.tessera.core.HealthSource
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
        addAll(HealthAccess.permissions(context, sources.filterIsInstance<HealthSource>()))
    }.filterNot { context.isAllowed(it) }

    /** Whether a widget has nothing of its own to show without it. The others only add something. */
    fun isEssential(permission: String): Boolean = permission !in EXTRAS

    private val EXTRAS = setOf(Manifest.permission.POST_NOTIFICATIONS, HealthAccess.RESTING, HealthAccess.DISTANCE, HealthAccess.CALORIES, HealthAccess.ALWAYS)
}

internal fun isAboutHealth(permission: String) = permission.startsWith("android.permission.health.")

internal fun Context.isAllowed(permission: String): Boolean =
    if (isAboutHealth(permission) && Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) permission in HealthAccess.given
    else checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
