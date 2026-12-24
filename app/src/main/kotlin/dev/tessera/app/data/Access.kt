package dev.tessera.app.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dev.tessera.core.CalendarSource
import dev.tessera.core.StepsSource
import dev.tessera.core.WidgetTemplate

object Access {
    /** Android permissions that [template] needs on this version of Android and does not have yet. */
    fun missing(context: Context, template: WidgetTemplate): List<String> = buildList {
        if (template.sources.values.any { it is CalendarSource }) add(Manifest.permission.READ_CALENDAR)
        if (template.sources.values.any { it is StepsSource } && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            add(Manifest.permission.ACTIVITY_RECOGNITION)
        }
        if (template.alerts.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }.filterNot { context.isAllowed(it) }
}

internal fun Context.isAllowed(permission: String): Boolean =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
