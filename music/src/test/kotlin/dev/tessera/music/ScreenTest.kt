package dev.tessera.music

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.provider.Settings
import android.view.View
import android.widget.TextView
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The pictures end up in `music/build/screens`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(shadows = [ShadowPlayer::class, ShadowSessions::class], qualifiers = "w411dp-h1100dp-notnight-xhdpi")
class ScreenTest {
    private val output = File("build/screens").apply { mkdirs() }

    private fun open(name: String): MainActivity {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val view = activity.window.decorView
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(picture))
        File(output, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return activity
    }

    private fun MainActivity.text(id: Int) = findViewById<TextView>(id).text.toString()
    private fun MainActivity.tap(id: Int) = findViewById<View>(id).performClick().let { shadowOf(this).nextStartedActivity }

    @Test fun `it says that it is off, and leads to the setting and to what Android asks for first`() {
        sessions.isAllowed = false
        val screen = open("off")
        assertEquals("It is off", screen.text(R.id.state))
        val setting = screen.tap(R.id.open_setting)
        assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS, setting.action)
        assertEquals(ComponentName(app, SessionListener::class.java).flattenToString(), setting.getStringExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME))
        assertEquals(View.VISIBLE, screen.findViewById<View>(R.id.refused).visibility)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS to "package:dev.tessera.music", screen.tap(R.id.open_app_info).run { action to dataString })
    }

    @Test fun `it says that it is on`() {
        val screen = open("on")
        assertEquals("It is on", screen.text(R.id.state))
        assertEquals(View.GONE, screen.findViewById<View>(R.id.refused).visibility)
    }

    @Test @Config(sdk = [28]) fun `older phones have a list of all such apps, and refuse nothing`() {
        sessions.isAllowed = false
        val screen = open("off-28")
        assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, screen.tap(R.id.open_setting).action)
        assertEquals(View.GONE, screen.findViewById<View>(R.id.refused).visibility)
        assertEquals("This app does not look at your notifications. It has no use for them.", screen.getString(R.string.notifications))
    }

    @Test @Config(qualifiers = "w320dp-h1100dp-night-xhdpi") fun `a narrow phone with large letters in the dark`() {
        sessions.isAllowed = false
        RuntimeEnvironment.setFontScale(1.5f)
        open("off-large-dark")
    }

    @Test fun `it asks for nothing else, and wants no notifications`() {
        val packages = app.packageManager
        val requested = packages.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().toList()
        assertEquals(listOf("dev.tessera.permission.MUSIC"), requested)
        assertEquals(false, Manifest.permission.INTERNET in requested)
        val data = packages.getServiceInfo(ComponentName(app, SessionListener::class.java), PackageManager.GET_META_DATA).metaData
        assertEquals("", data.getString("android.service.notification.default_filter_types"))
        assertEquals("conversations|alerting|silent|ongoing", data.getString("android.service.notification.disabled_filter_types"))
    }
}
