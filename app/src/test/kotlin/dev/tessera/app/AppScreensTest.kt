package dev.tessera.app

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.work.testing.WorkManagerTestInitHelper
import dev.tessera.app.ui.MainActivity
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Walks through the app. The pictures end up in `app/build/screens`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-night-xhdpi")
class AppScreensTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val output = File("build/screens").apply { mkdirs() }

    @Before fun startWorkManager() = WorkManagerTestInitHelper.initializeTestWorkManager(RuntimeEnvironment.getApplication())

    private fun capture(name: String) {
        // The previews are composed off the main thread, so give them a moment to arrive.
        repeat(10) { Thread.sleep(60); rule.waitForIdle() }
        rule.runOnUiThread {
            val window = rule.activity.window
            val bitmap = Bitmap.createBitmap(window.decorView.width, window.decorView.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(window, bitmap, {}, Handler(Looper.getMainLooper()))
            File(output, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun waitForText(text: String, substring: Boolean = false) =
        rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring).fetchSemanticsNodes().isNotEmpty() }

    private fun json(): SemanticsNodeInteraction = rule.onNodeWithContentDescription("Template JSON")

    private fun jsonText() = json().fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)!!.text

    @Test fun opensAPresetEditsAndSavesIt() {
        waitForText("Gold")
        capture("home")
        rule.onNodeWithText("Gold").performClick()
        waitForText("Sample data. Connects to api.coingecko.com")
        capture("editor-json")
        rule.onNodeWithContentDescription("Back").performClick()

        // Saving also refreshes, so from here on this uses a preset that needs no network.
        waitForText("Daily deck")
        rule.onNodeWithText("Daily deck").performClick()
        waitForText("Works offline")
        val good = jsonText()
        json().performTextReplacement(good.replaceFirst("\"label\"", "\"lable\""))
        waitForText("Unknown key \"lable\"", substring = true)
        rule.onNodeWithText("Add to home screen").assertIsNotEnabled()
        capture("editor-error")

        json().performTextReplacement(good.replace("\"name\": \"Daily deck\"", "\"name\": \"My deck\""))
        waitForText("My deck")
        rule.onNodeWithText("Save").assertIsEnabled().performClick()
        waitForText("Saved")
        rule.onNodeWithText("Save").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Back").performClick()
        waitForText("Your widgets")
        capture("home-saved")
    }

    @Test fun styleChangesAreWrittenToTheJson() {
        rule.onNodeWithText("New widget").performClick()
        waitForText("Works offline")
        rule.onNodeWithText("Style").performClick()
        rule.onNodeWithText("Light").performClick()
        rule.onNodeWithContentDescription("Blue").performClick()
        rule.onNodeWithText("Mono").performClick()
        capture("editor-style")
        rule.onNodeWithText("JSON").performClick()
        assertTrue(jsonText(), listOf("\"mode\": \"light\"", "\"accent\": \"#2563EB\"", "\"font\": \"mono\"").all { it in jsonText() })
    }
}
