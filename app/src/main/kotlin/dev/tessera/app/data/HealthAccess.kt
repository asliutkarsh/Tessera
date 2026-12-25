package dev.tessera.app.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.permission.HealthPermission.Companion.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import dev.tessera.core.HealthSource
import dev.tessera.core.HeartSource
import dev.tessera.core.SleepSource
import dev.tessera.core.WorkoutsSource
import kotlinx.coroutines.CancellationException

/** Health Connect is part of Android since version 14. Before that it is an app, which has its own list of what is allowed. */
object HealthAccess {
    const val APP = "com.google.android.apps.healthdata"

    val SLEEP = HealthPermission.getReadPermission(SleepSessionRecord::class)
    val PULSE = HealthPermission.getReadPermission(HeartRateRecord::class)
    val RESTING = HealthPermission.getReadPermission(RestingHeartRateRecord::class)
    val SPORT = HealthPermission.getReadPermission(ExerciseSessionRecord::class)
    val DISTANCE = HealthPermission.getReadPermission(DistanceRecord::class)
    val CALORIES = HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class)
    const val ALWAYS = PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND

    /** What the app of Health Connect last said. Android itself does not know it, and asking takes a moment. */
    @Volatile var given = emptySet<String>()
        private set

    /** Not on Android 8, in a work profile, or where the maker left it out. */
    fun isPossible(context: Context) = HealthConnectClient.getSdkStatus(context) != HealthConnectClient.SDK_UNAVAILABLE

    /** Whether the app has to be installed or updated first. */
    fun needsApp(context: Context) = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED

    /** Without this one there is nothing to show, while the others only add something. */
    fun main(source: HealthSource): String = when (source) {
        is SleepSource -> SLEEP
        is HeartSource -> PULSE
        is WorkoutsSource -> SPORT
    }

    /** Everything that [sources] can make use of here. */
    fun permissions(context: Context, sources: List<HealthSource>): List<String> {
        if (sources.isEmpty() || !isPossible(context)) return emptyList()
        return buildSet {
            sources.forEach { source ->
                add(main(source))
                if (source is HeartSource) add(RESTING)
                if (source is WorkoutsSource) addAll(listOf(DISTANCE, CALORIES))
            }
            if (canReadAlways(context)) add(ALWAYS)
        }.toList()
    }

    /** Older versions only let an app read while it is open. */
    fun canReadAlways(context: Context): Boolean = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE &&
        HealthConnectClient.getOrCreate(context).features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) ==
        HealthConnectFeatures.FEATURE_STATUS_AVAILABLE

    fun add(permissions: Set<String>) {
        given = given + permissions
    }

    /** Everything that is allowed now. */
    suspend fun look(client: HealthConnectClient): Set<String> = client.permissionController.getGrantedPermissions().also { given = it }

    /** Brings [given] up to date, and says whether that was necessary. */
    suspend fun look(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE || HealthConnectClient.getSdkStatus(context) != HealthConnectClient.SDK_AVAILABLE) return false
        val before = given
        return try {
            look(HealthConnectClient.getOrCreate(context)) != before
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The app of Health Connect may be busy or being updated. What it said before is still the best guess.
            false
        }
    }

    /** Where to change what was once refused. */
    fun openSettings(context: Context) {
        // The first one goes straight to this app, but not every version has it.
        val pages = listOf(
            Intent("android.health.connect.action.MANAGE_HEALTH_PERMISSIONS").putExtra(Intent.EXTRA_PACKAGE_NAME, context.packageName),
            Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS),
        )
        for (page in pages) try {
            return context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }
}
