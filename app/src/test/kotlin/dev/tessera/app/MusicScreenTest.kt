package dev.tessera.app

import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import dev.tessera.app.data.motionOf
import dev.tessera.app.ui.MainActivity
import dev.tessera.app.ui.MakerModel
import dev.tessera.app.ui.Subject
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the studio says about the add-on. The pictures end up in `app/build/screens`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-notnight-xhdpi")
class MusicScreenTest {
    @get:Rule(order = 0) val phone = PhoneRule()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()
    private val app = RuntimeEnvironment.getApplication()

    private val song = """
        { "name": "Song", "size": [360, 170], "data": { "song": { "type": "music" } }, "draw": [
          { "type": "rect", "width": 360, "height": 170, "fill": "#1D2233" },
          { "type": "image", "if": "has(song.cover)", "src": "song.cover", "x": 20, "y": 25, "width": 120, "height": 120, "rx": 18 },
          { "type": "text", "x": 160, "y": 70, "text": "{has(song.title) ? song.title : 'Nothing is playing'}", "size": 20, "weight": 700, "fill": "#FFFFFF", "maxWidth": 190 },
          { "type": "text", "if": "has(song.title)", "x": 160, "y": 95, "text": "{song.artist}", "size": 14, "fill": "#AAB0C8" },
          { "type": "rect", "if": "has(song.title)", "x": 160, "y": 120, "width": "180 * clamp(song_passed / max(song.total, 1), 0, 1)", "height": 6, "rx": 3, "fill": "#7CFFB2" }
        ], "taps": [ { "do": "media:play", "label": "Play or pause" } ] }"""

    private fun open(): String {
        val model = ViewModelProvider(rule.activity)[MakerModel::class.java]
        val id = runBlocking { app.graph.store.add(song) }
        rule.runOnUiThread { model.open(Subject(id)) }
        waitForText("Add to home screen")
        return id
    }

    private fun waitForText(text: String) = rule.waitUntil(30_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun capture(name: String) {
        repeat(12) { Thread.sleep(80); rule.waitForIdle() }
        rule.runOnUiThread {
            val window = rule.activity.window
            val bitmap = Bitmap.createBitmap(window.decorView.width, window.decorView.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(window, bitmap, {}, Handler(Looper.getMainLooper()))
            File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun `it says where the add-on is, then to switch it on, and then shows the song`() {
        val id = open()
        capture("music-missing")
        rule.onNodeWithText("Get the add-on").performScrollTo().performClick()
        assertEquals("https://github.com/asliutkarsh/Tessera/releases/latest", shadowOf(rule.activity).nextStartedActivity.dataString)
        comeBack { FakeAddOn.install(app, isOn = false) }
        waitForText("Open the add-on")
        capture("music-off")
        // The add-on says so as soon as it is switched on.
        shadowOf(app).grantPermissions("dev.tessera.permission.MUSIC")
        comeBack {
            FakeAddOn.install(app)
            FakeAddOn.plays("Harbour Lights")
            app.sendBroadcast(Intent("dev.tessera.action.MUSIC_CHANGED").setPackage(app.packageName))
        }
        rule.waitUntil(30_000) { runBlocking { app.graph.store.contents(id, motionOf(song)!!).first().run { errors.isEmpty() && "Harbour Lights" in "${data["song"]}" } } }
        assertEquals(0, rule.onAllNodesWithText("Open the add-on").fetchSemanticsNodes().size)
        capture("music-on")
    }

    @Test @Config(qualifiers = "w320dp-h891dp-night-xhdpi") fun `a narrow phone with large letters in the dark`() {
        RuntimeEnvironment.setFontScale(1.5f)
        open()
        rule.onNodeWithText("Get the add-on").performScrollTo()
        capture("music-missing-large-dark")
    }

    private fun comeBack(meanwhile: () -> Unit) {
        rule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        meanwhile()
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    }
}
