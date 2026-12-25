package dev.tessera.app.widget

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.KeyEvent
import dev.tessera.core.motion.Control
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What a widget can change on the phone itself. None of it needs a permission. */
class Controls(private val context: Context) {
    private val cameras by lazy { context.getSystemService(CameraManager::class.java) }
    private val audio by lazy { context.getSystemService(AudioManager::class.java) }

    @Volatile private var isOn = false
    private val answered = CountDownLatch(1)

    /** Android says at once how the torch stands, and then whenever somebody turns it on or off. */
    private val light: String? by lazy {
        val id = if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)) null
        else cameras.cameraIdList.find { cameras.getCameraCharacteristics(it)[CameraCharacteristics.FLASH_INFO_AVAILABLE] == true }
        if (id != null) cameras.registerTorchCallback(object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                if (cameraId == id) isOn = enabled
                answered.countDown()
            }
        }, Handler(HandlerThread("torch").apply { start() }.looper))
        id
    }

    /** Takes a moment when it is asked for the first time. */
    fun isTorchOn(): Boolean = try {
        if (light != null) answered.await(PATIENCE, TimeUnit.MILLISECONDS)
        isOn
    } catch (_: CameraAccessException) {
        false
    }

    /** Returns what to tell the user if it cannot be done. */
    suspend fun switch(control: Control): String? = withContext(Dispatchers.IO) {
        try {
            when (control) {
                Control.TORCH -> {
                    val wanted = !isTorchOn()
                    cameras.setTorchMode(light ?: return@withContext "This phone has no torch", wanted)
                    repeat(10) { if (isOn != wanted) delay(PATIENCE / 10) }
                }
                Control.RINGER -> ring(audio.ringerMode != AudioManager.RINGER_MODE_NORMAL)
                Control.RING -> ring(true)
                Control.VIBRATE -> ring(false)
                Control.LOUDER -> volume(AudioManager.ADJUST_RAISE)
                Control.QUIETER -> volume(AudioManager.ADJUST_LOWER)
                Control.MUTE -> volume(AudioManager.ADJUST_TOGGLE_MUTE)
                Control.PLAY -> press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                Control.NEXT -> press(KeyEvent.KEYCODE_MEDIA_NEXT)
                Control.PREVIOUS -> press(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            }
            null
        } catch (_: CameraAccessException) {
            "The torch cannot be used while the camera is open"
        } catch (_: SecurityException) {
            "Turn off Do Not Disturb first"
        }
    }

    private fun ring(aloud: Boolean) {
        audio.ringerMode = if (aloud) AudioManager.RINGER_MODE_NORMAL else AudioManager.RINGER_MODE_VIBRATE
    }

    private fun volume(change: Int) = audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, change, 0)

    /** The same as a key on headphones, for whichever app plays. */
    private suspend fun press(key: Int) {
        val now = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, key, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, key, 0))
        // It takes the app a moment to begin or to stop.
        delay(PATIENCE)
    }

    private companion object {
        /** In milliseconds. */
        const val PATIENCE = 500L
    }
}
