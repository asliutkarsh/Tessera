package dev.tessera.app.data

import android.app.AlarmManager
import android.content.Context
import android.os.BatteryManager
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The `device` source. Everything here is readable without asking for a permission. */
class DeviceReader(private val context: Context) {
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
