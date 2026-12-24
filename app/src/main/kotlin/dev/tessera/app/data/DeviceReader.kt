package dev.tessera.app.data

import android.app.AlarmManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The `device` source. Everything here is readable without asking for a permission. */
class DeviceReader(private val context: Context) {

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
                put("level", battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
                put("charging", battery.isCharging)
            }
            putJsonObject("alarm") {
                put("next", alarms.nextAlarmClock?.triggerTime)
            }
        }
    }
}
