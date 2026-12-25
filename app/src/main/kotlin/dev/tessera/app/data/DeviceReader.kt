package dev.tessera.app.data

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.storage.StorageManager
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The `device` source. Everything here is readable without asking for a permission. */
class DeviceReader(private val context: Context, private val torch: () -> Boolean) {

    /** Whether the internet can be reached, so that a site that does not answer has itself to blame. */
    fun isOnline(): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        return connectivity.getNetworkCapabilities(connectivity.activeNetwork ?: return false)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    fun read(): JsonObject {
        val battery = context.getSystemService(BatteryManager::class.java)
        val alarms = context.getSystemService(AlarmManager::class.java)
        return buildJsonObject {
            putJsonObject("battery") {
                // Android keeps the last message about the battery for whoever asks.
                val last = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                // Some phones do not answer the question for the level, but with a number far below zero.
                val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 }
                    ?: last?.run { getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1) }?.takeIf { it in 0..100 }
                level?.let { put("level", it) }
                put("charging", battery.isCharging)
                last?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.takeIf { it > 0 }?.let { put("temperature", it / 10.0) }
            }
            putJsonObject("alarm") {
                put("next", alarms.nextAlarmClock?.triggerTime)
            }
            storage()?.let { (free, total) -> put("storage", share(free, total)) }
            val memory = ActivityManager.MemoryInfo().also(context.getSystemService(ActivityManager::class.java)::getMemoryInfo)
            put("memory", share(memory.availMem / GIBI, memory.totalMem / GIBI))
            put("network", network())
            val audio = context.getSystemService(AudioManager::class.java)
            put("ringer", when (audio.ringerMode) { AudioManager.RINGER_MODE_NORMAL -> "ring"; AudioManager.RINGER_MODE_VIBRATE -> "vibrate"; else -> "silent" })
            val loudest = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            put("volume", if (audio.isStreamMute(AudioManager.STREAM_MUSIC)) 0 else audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / loudest)
            put("playing", audio.isMusicActive)
            put("torch", torch())
            put("model", Build.MODEL)
            put("android", Build.VERSION.RELEASE)
        }
    }

    private fun share(free: Double, total: Double) = buildJsonObject {
        fun round(value: Double) = (value * 10).roundToInt() / 10.0
        put("used", round(total - free))
        put("free", round(free))
        put("total", round(total))
    }

    /** Free and all, in GB as they are printed on the box. */
    private fun storage(): Pair<Double, Double>? = try {
        val storage = context.getSystemService(StorageStatsManager::class.java)
        storage.getFreeBytes(StorageManager.UUID_DEFAULT) / GIGA to storage.getTotalBytes(StorageManager.UUID_DEFAULT) / GIGA
    } catch (_: IOException) {
        null
    }

    private fun network(): String {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val now = connectivity.getNetworkCapabilities(connectivity.activeNetwork ?: return "none") ?: return "none"
        return when {
            now.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || now.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "wifi"
            now.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
            // Something like a VPN, which says no more than that there is one.
            else -> "wifi"
        }
    }

    private companion object {
        const val GIGA = 1e9
        const val GIBI = 1024.0 * 1024 * 1024
    }
}
