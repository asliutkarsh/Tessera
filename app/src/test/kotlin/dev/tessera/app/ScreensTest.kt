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
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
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
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.buffer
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

    @Test fun `ready-made widgets are found by theme and by words`() {
        waitForText("What should your widget show?")
        val list = rule.onAllNodes(hasScrollAction()).onFirst()
        waitForText("Ready to use, or to change")
        list.performScrollToNode(hasText("Battery cat", ignoreCase = true))
        rule.onNodeWithText("Weather").performScrollTo().performClick()
        list.performScrollToNode(hasText("Mumbai harbour"))
        rule.onAllNodesWithText("Battery cat", ignoreCase = true).assertCountEquals(0)
        // The themes stay in reach, however far down it is.
        rule.onNodeWithText("Weather").assertIsDisplayed()
        capture("gallery-theme")
        rule.onNodeWithText("All").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Search").performClick()
        rule.onNodeWithContentDescription("Search widgets").performTextInput("goldf")
        waitForText("Fish tank clock")
        rule.onAllNodesWithText("Mumbai harbour").assertCountEquals(0)
        capture("gallery-search")
        rule.onNodeWithContentDescription("Search widgets").performTextInput(" xylophone")
        waitForText("There is no such widget yet", substring = true)
        rule.onNodeWithContentDescription("Close the search").performClick()
        waitForText("Battery Cat")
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

    @Test fun `it can be watched while it is drawn`() {
        val graph = org.robolectric.RuntimeEnvironment.getApplication().graph
        val fish = dev.tessera.app.ui.Gallery(rule.activity).json("fish")!!
        val answer = okio.Pipe(1_000_000)
        val http = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("")
                .body(answer.source.buffer().asResponseBody()).build()
        }.build()
        val writer = dev.tessera.core.ai.MotionWriter(dev.tessera.core.ai.AiClient(http, graph.aiAccounts::saveCredential), { error("No network") }, graph.stages.ruler) { graph.stages.locale }
        val maker = MakerModel(rule.activity.application, graph.store, writer, graph.aiAccounts, graph.home, androidx.lifecycle.SavedStateHandle())
        kotlinx.coroutines.runBlocking {
            graph.aiAccounts.save(dev.tessera.core.ai.AiConnection(dev.tessera.core.ai.AiProvider.GEMINI, "not-a-real-key", "gemini-flash-latest"))
        }
        rule.runOnUiThread { rule.activity.setContent { TesseraTheme { dev.tessera.app.ui.Screens(maker) } } }
        waitForText("Drawn by Gemini", substring = true)
        rule.onNodeWithContentDescription("Describe your widget").performTextInput("A goldfish that swims around the time")
        rule.onNodeWithContentDescription("Create").performClick()
        waitForText("Thinking up a design")
        capture("drawing-1")

        val sink = answer.sink.buffer()
        fun say(text: String, end: String = "") {
            sink.writeUtf8("""data: {"candidates":[{"content":{"parts":[{"text":${kotlinx.serialization.json.JsonPrimitive(text)}}]}$end}]}""" + "\n\n").flush()
        }
        say(fish.take(fish.length * 45 / 100))
        waitForText("Drawing")
        capture("drawing-2")
        say(fish.drop(fish.length * 45 / 100), ""","finishReason":"STOP"""")
        sink.close()
        waitForText("Add to home screen")
        capture("drawing-3")
        back()
        waitForText("Yours")
        rule.onNodeWithText("Fish tank clock").performScrollTo()
        capture("home-yours")
    }
}
