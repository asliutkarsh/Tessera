package dev.tessera.app.data

import android.Manifest
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.SystemClock
import dev.tessera.core.StepReading
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Asks the phone's step counter, which counts on its own and uses hardly any battery. */
class StepReader(private val context: Context) {

    /** Null when the sensor did not answer, which some do until the first step after a restart. */
    suspend fun read(): StepReading? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !context.isAllowed(Manifest.permission.ACTIVITY_RECOGNITION)) {
            throw UnavailableException("Allow physical activity access in the app")
        }
        val sensors = context.getSystemService(SensorManager::class.java)
        val counter = sensors.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
            ?: throw UnavailableException("This phone has no step counter")
        val steps = withTimeoutOrNull(TIMEOUT_MILLIS) { sensors.next(counter) } ?: return null
        return StepReading(steps.toLong(), System.currentTimeMillis() - SystemClock.elapsedRealtime())
    }

    private suspend fun SensorManager.next(sensor: Sensor): Float = suspendCancellableCoroutine { continuation ->
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                unregisterListener(this)
                if (continuation.isActive) continuation.resume(event.values[0])
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }
        continuation.invokeOnCancellation { unregisterListener(listener) }
        registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
    }

    private companion object {
        const val TIMEOUT_MILLIS = 4_000L
    }
}
