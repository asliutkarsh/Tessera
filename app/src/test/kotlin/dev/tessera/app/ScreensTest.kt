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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.lifecycle.ViewModelProvider
import dev.tessera.app.ui.MainActivity
import dev.tessera.app.ui.MakerModel
import dev.tessera.app.ui.TesseraTheme
import java.io.File
import kotlinx.coroutines.flow.first
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.buffer
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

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
        // The list is there a moment later than the rest.
        rule.waitUntil(30_000) { runCatching { rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Water")) }.isSuccess }
        capture("home-further")
        rule.onNodeWithText("Water").performClick()
        waitForText("Add to home screen")
        capture("studio-small")
        rule.waitUntil(30_000) { rule.onAllNodes(hasContentDescription("Add a glass")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Add a glass").performClick()
        capture("studio-small-tapped")
        back()
        waitForText("Water")
    }

    @Test @Config(sdk = [26, 36]) fun `the list is still where it was after a look at a widget, and when the phone is turned`() {
        waitForText("What should your widget show?")
        waitForText("Ready to use, or to change")
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Mumbai harbour"))
        rule.onNodeWithText("Mumbai harbour").performClick()
        waitForText("Add to home screen")
        back()
        waitForText("Mumbai harbour")
        rule.waitUntil(30_000) { rule.onAllNodesWithText("Add to home screen").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithText("Mumbai harbour").assertIsDisplayed()
        rule.onAllNodesWithText("What should your widget show?").assertCountEquals(0)
        val before = rule.onNodeWithText("Mumbai harbour").fetchSemanticsNode().positionInRoot.y
        rule.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipe(Offset(10f, height * 0.3f), Offset(10f, height * 0.4f), 400) }
        rule.waitForIdle()
        assertTrue(rule.onNodeWithText("Mumbai harbour").fetchSemanticsNode().positionInRoot.y > before)
        rule.activityRule.scenario.recreate()
        waitForText("Mumbai harbour")
        rule.onNodeWithText("Mumbai harbour").assertIsDisplayed()
    }

    @Test @Config(sdk = [26]) fun `the keyboard stays away until somebody wants to type`() {
        waitForText("What should your widget show?")
        rule.onNodeWithContentDescription("Describe your widget").assertIsNotFocused()
        rule.onNodeWithContentDescription("Describe your widget").performClick().assertIsFocused()
    }

    @Test @Config(qualifiers = "w411dp-h891dp-night-xhdpi") fun `a weather widget in the dark`() {
        waitForText("What should your widget show?")
        waitForText("Ready to use, or to change")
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
        rule.onNodeWithContentDescription("Search widgets").performImeAction()
        rule.onNodeWithContentDescription("Search widgets").assertIsNotFocused()
        rule.onNodeWithContentDescription("Search widgets").performTextInput(" xylophone")
        waitForText("There is no such widget yet", substring = true)
        rule.onNodeWithContentDescription("Close the search").performClick()
        waitForText("One pill for all")
    }

    @Test fun `several widgets become a stack`() {
        waitForText("What should your widget show?")
        rule.onNodeWithContentDescription("Make a stack").performClick()
        waitForText("Pick at least two")
        rule.onAllNodesWithText("One pill for all").assertCountEquals(0)
        val list = rule.onAllNodes(hasScrollAction()).onFirst()
        rule.waitUntil(30_000) { runCatching { list.performScrollToNode(hasText("Halftone dial")) }.isSuccess }
        rule.onNodeWithText("Two inks").performClick()
        rule.onNodeWithText("Halftone dial").performClick()
        capture("stack")
        rule.onNodeWithText("Stack these 2").performClick()
        waitForText("Add to home screen")
        waitForContent("Next in Stack")
        capture("studio-stack")
        rule.onNodeWithContentDescription("Next in Stack").performClick()
        waitForContent("Next in Stack")
        capture("studio-stack-next")
        back()
        waitForText("Yours")
    }

    /** Opens a widget that comes with the app. */
    private fun open(name: String) {
        rule.waitUntil(30_000) { rule.onAllNodesWithText("Add to home screen").fetchSemanticsNodes().isEmpty() }
        val list = rule.onAllNodes(hasScrollAction()).onFirst()
        rule.waitUntil(30_000) { runCatching { list.performScrollToNode(hasContentDescription("Search") or hasContentDescription("Search widgets")) }.isSuccess }
        val button = rule.onAllNodes(hasContentDescription("Search"))
        if (button.fetchSemanticsNodes().isNotEmpty()) button.onFirst().performClick()
        rule.onNodeWithContentDescription("Search widgets").performTextReplacement(name)
        val widget = hasText(name) and hasClickAction() and !hasSetTextAction()
        rule.waitUntil(30_000) { runCatching { list.performScrollToNode(widget) }.isSuccess }
        rule.onNode(widget).performClick()
        waitForText("Add to home screen")
    }

    private fun waitForContent(description: String) =
        rule.waitUntil(30_000) { rule.onAllNodes(hasContentDescription(description)).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `a list is an example until it is written, and then it can be ticked off`() {
        open("Tick list")
        rule.onNodeWithText("What you see is an example").assertIsDisplayed()
        waitForContent("Tick off Call the dentist")
        rule.onNodeWithContentDescription("Tick off Call the dentist").performClick()
        capture("list-example")
        rule.onNodeWithText("What there is to do").performClick()
        rule.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("Milk\nBread\n\n Tea ")
        rule.onNodeWithText("Save").performClick()
        waitForText("Milk, Bread, Tea")
        waitForContent("Tick off Bread")
        rule.onNodeWithContentDescription("Tick off Bread").performClick()
        capture("list-mine")
        rule.onNodeWithText("Milk, Bread, Tea").performClick()
        rule.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement("Milk\nBread")
        rule.onNodeWithText("Save").performClick()
        waitForText("Milk, Bread")
        val graph = org.robolectric.RuntimeEnvironment.getApplication().graph
        val (id) = kotlinx.coroutines.runBlocking { graph.store.widgets.first() }.map { it.id }
        val lines = dev.tessera.core.Own.lines(kotlinx.coroutines.runBlocking { graph.store.answer(id, "todo") })
        org.junit.Assert.assertEquals("what is done stays done", listOf("Milk" to false, "Bread" to true), lines.map { it.text to it.done })
    }

    @Test fun `apps and days are picked from what there is`() {
        val packages = shadowOf(org.robolectric.RuntimeEnvironment.getApplication().packageManager)
        listOf("Maps" to "a.maps", "Music" to "b.music", "Notes" to "c.notes").forEach { (name, address) ->
            val activity = android.content.ComponentName(address, "$address.Main")
            packages.addActivityIfNotPresent(activity).apply { nonLocalizedLabel = name }
            packages.addIntentFilterForActivity(activity, android.content.IntentFilter(android.content.Intent.ACTION_MAIN).apply { addCategory(android.content.Intent.CATEGORY_LAUNCHER) })
        }
        open("Gliding dock")
        waitForContent("Choose apps")
        rule.onNodeWithText("What you see is an example").performClick()
        waitForText("Notes")
        rule.onNodeWithText("Notes").performClick()
        rule.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("ma")
        rule.onNodeWithText("Maps").performClick()
        rule.onNodeWithText("Apps (2 of 5)").assertIsDisplayed()
        rule.onNodeWithText("Save").performClick()
        waitForText("Notes, Maps")
        waitForContent("Open Maps")
        capture("apps-mine")
        back()
        open("Trip countdown")
        rule.onNodeWithText("Day of the trip").performClick()
        rule.onNodeWithText("Save").performClick()
        waitForText("Change")
        capture("day-mine")
    }

    @Test fun `what a tap opens can be picked`() {
        val packages = shadowOf(org.robolectric.RuntimeEnvironment.getApplication().packageManager)
        listOf("Forecast" to "a.weather", "Notes with a rather long name" to "c.notes").forEach { (name, address) ->
            val activity = android.content.ComponentName(address, "$address.Main")
            packages.addActivityIfNotPresent(activity).apply { nonLocalizedLabel = name }
            for (category in listOfNotNull(android.content.Intent.CATEGORY_LAUNCHER, "android.intent.category.APP_WEATHER".takeIf { name == "Forecast" })) {
                packages.addIntentFilterForActivity(activity, android.content.IntentFilter(android.content.Intent.ACTION_MAIN).apply { addCategory(category); addCategory(android.content.Intent.CATEGORY_DEFAULT) })
            }
        }
        open("Weather frog")
        rule.onNodeWithText("Tessera").performScrollTo().assertIsSelected()
        capture("tap-usual")
        rule.onNodeWithText("Weather app").performClick()
        rule.waitUntil(30_000) { runCatching { rule.onNodeWithText("Weather app").assertIsSelected() }.isSuccess }
        rule.onNodeWithText("Other app").performClick()
        waitForText("Notes with a rather long name")
        rule.onNodeWithText("Notes with a rather long name").performClick()
        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(30_000) { runCatching { rule.onNodeWithText("Notes with a rather long name").assertIsSelected() }.isSuccess }
        rule.onNodeWithText("Notes with a rather long name").performScrollTo()
        capture("tap-other")
        rule.onNodeWithText("Tessera").performClick()
        rule.waitUntil(30_000) { runCatching { rule.onNodeWithText("Tessera").assertIsSelected() }.isSuccess }
        rule.onNodeWithText("Other app").assertIsDisplayed()
    }

    @Test fun `a picture from another app is ready to be described`() {
        waitForText("What should your widget show?")
        capture("picture-none")
        rule.onNodeWithContentDescription("Settings").performClick()
        waitForText("AI providers")
        val share = android.content.Intent(android.content.Intent.ACTION_SEND).setType("image/jpeg").putExtra(android.content.Intent.EXTRA_STREAM, OtherApp.photo())
        rule.runOnUiThread { androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(rule.activity, share) }
        waitForContent("Your picture")
        rule.onNodeWithText("What should your widget show?").assertIsDisplayed()
        rule.onNodeWithContentDescription("Create").assertIsEnabled()
        rule.onNodeWithContentDescription("Describe your widget").performTextInput("Like this, but with my battery")
        capture("picture-shared")
        rule.onNodeWithContentDescription("Remove the picture").performClick()
        rule.onNodeWithText("Make it look like a picture").assertIsDisplayed()

        open("Halftone dial")
        capture("picture-change-none")
        rule.runOnUiThread { model.addPicture(OtherApp.photo()) }
        waitForContent("Your picture")
        rule.onNodeWithContentDescription("Your picture").performScrollTo()
        capture("picture-change")
        rule.onNodeWithContentDescription("Change").assertIsEnabled()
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

    @Test fun `a matching set appears one by one`() {
        val graph = org.robolectric.RuntimeEnvironment.getApplication().graph
        val gallery = dev.tessera.app.ui.Gallery(rule.activity)
        val painter = SetPainter { gallery.json(mapOf("clock" to "fish", "weather" to "weather-frog", "battery" to "fox-tail", "calendar" to "meeting").getValue(it))!! }
        val ai = dev.tessera.core.ai.AiClient(okhttp3.OkHttpClient.Builder().addInterceptor(painter).build(), graph.aiAccounts::saveCredential)
        val writer = dev.tessera.core.ai.MotionWriter(ai, { dev.tessera.core.FetchResult.Success("{}".encodeToByteArray()) }, graph.stages.ruler) { graph.stages.locale }
        val sets = dev.tessera.app.ui.SetModel(rule.activity.application, graph.store, dev.tessera.core.ai.SetWriter(ai, writer), graph.aiAccounts, graph.home, androidx.lifecycle.SavedStateHandle())
        rule.runOnUiThread { rule.activity.setContent { TesseraTheme { dev.tessera.app.ui.Screens(model, sets) } } }
        waitForText("Make a matching set")
        rule.onNodeWithText("Make a matching set").performClick()
        waitForText("What should they look like?")
        capture("set-empty")
        waitForText("only one if you copy it", substring = true)
        kotlinx.coroutines.runBlocking {
            graph.aiAccounts.save(dev.tessera.core.ai.AiConnection(dev.tessera.core.ai.AiProvider.GEMINI, "not-a-real-key", "gemini-flash-latest"))
        }
        rule.onNodeWithText("Misty mountains").performClick()
        rule.onNodeWithText("Make these 4 widgets").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("City for the weather").performScrollTo().performTextInput("Pune, India")
        waitForText("5 requests to Gemini", substring = true)
        capture("set-described")
        painter.held = "weather"
        rule.onNodeWithText("Make these 4 widgets").performScrollTo().performClick()
        waitForText("Stop")
        val list = { rule.onAllNodes(hasScrollAction()).onFirst() }
        rule.waitUntil(30_000) { rule.waitForIdle(); sets.set.missing.size == 1 }
        capture("set-drawing")
        back()
        waitForText("3 of 4 widgets are ready", substring = true)
        capture("set-home")
        rule.onNodeWithText("Being drawn", substring = true).performClick()
        painter.goOn()
        rule.waitUntil(30_000) { rule.waitForIdle(); sets.set.missing.isEmpty() && !sets.isWorking }
        capture("set-done")
        list().performScrollToNode(hasText("Make another set"))
        rule.onNodeWithText("Warmer colours").performClick()
        capture("set-done-further")
        list().performScrollToNode(hasContentDescription("Add Fish tank clock to the home screen"))
        rule.onNodeWithContentDescription("Add Fish tank clock to the home screen").assertIsDisplayed()
        rule.onAllNodesWithText("Fish tank clock").onFirst().assertIsDisplayed()
        rule.runOnUiThread { model.open(dev.tessera.app.ui.Subject(id = sets.set.members.first().id)) }
        waitForText("Add to home screen")
        back()
        waitForContent("Add Fish tank clock to the home screen")
        back()
        waitForText("What should your widget show?")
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
