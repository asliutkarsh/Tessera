package dev.tessera.app

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import dev.tessera.app.ui.MainActivity
import dev.tessera.app.ui.MakerModel
import dev.tessera.app.ui.TesseraTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Walks through the app. The pictures end up in `app/build/screens`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-notnight-xhdpi")
class ScreensTest {
    @get:Rule(order = 0) val phone = PhoneRule()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()
    private val output = File("build/screens").apply { mkdirs() }
    private val model by lazy { ViewModelProvider(rule.activity)[MakerModel::class.java] }

    private fun capture(name: String) {
        // The widgets are painted off the main thread, so give them a moment to arrive.
        repeat(12) { Thread.sleep(80); rule.waitForIdle() }
        rule.runOnUiThread {
            val window = rule.activity.window
            val bitmap = Bitmap.createBitmap(window.decorView.width, window.decorView.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(window, bitmap, {}, Handler(Looper.getMainLooper()))
            File(output, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun waitForText(text: String, substring: Boolean = false) =
        rule.waitUntil(30_000) { rule.onAllNodesWithText(text, substring).fetchSemanticsNodes().isNotEmpty() }

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    @Test fun `from the first look to a ready-made widget`() {
        waitForText("What should your widget show?")
        capture("home")
        rule.onNodeWithContentDescription("Create").assertIsNotEnabled()
        rule.onNodeWithText("Sleepy cat battery").performClick()
        rule.onNodeWithContentDescription("Create").assertIsEnabled()
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Water"))
        capture("home-further")
        rule.onNodeWithText("Water").performClick()
        waitForText("Add to home screen")
        capture("studio-small")
        rule.waitUntil(30_000) { rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("Add a glass")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Add a glass").performClick()
        capture("studio-small-tapped")
        back()
        waitForText("What should your widget show?")
    }

    @Test @Config(qualifiers = "w411dp-h891dp-night-xhdpi") fun `a weather widget in the dark`() {
        waitForText("What should your widget show?")
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Mumbai harbour"))
        capture("home-dark")
        rule.onNodeWithText("Mumbai harbour").performClick()
        waitForText("Add to home screen")
        capture("studio-large-dark")
    }

    @Test fun `without an AI it asks which one to use`() {
        waitForText("What should your widget show?")
        rule.onNodeWithContentDescription("Describe your widget").performTextInput("A sleepy cat")
        rule.onNodeWithContentDescription("Create").performClick()
        waitForText("Which AI should draw?")
        rule.onNodeWithText("Connect an AI").performClick()
        waitForText("AI providers")
        capture("settings")
        back()
        waitForText("Which AI should draw?")
        rule.onNodeWithText("1. Copy request").performClick()
        waitForText("1. Copied")
        // The sheet has a window of its own, which cannot be captured, so this shows what is in it.
        rule.runOnUiThread { rule.activity.setContent { TesseraTheme { Box(Modifier.fillMaxSize(), Alignment.BottomCenter) { dev.tessera.app.ui.AiChoices(model, onConnect = {}) } } } }
        capture("ai-sheet")
    }
}
