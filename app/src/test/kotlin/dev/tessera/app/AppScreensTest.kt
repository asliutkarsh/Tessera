package dev.tessera.app

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.WindowManager
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import dev.tessera.app.ui.AppViewModel
import dev.tessera.app.ui.DataPage
import dev.tessera.app.ui.MainActivity
import dev.tessera.app.ui.NewWidgetChoices
import dev.tessera.app.ui.TesseraTheme
import dev.tessera.app.ui.ai.AiSheetContent
import dev.tessera.app.ui.ai.AiViewModel
import dev.tessera.app.ui.settings.ProviderScreen
import dev.tessera.app.ui.settings.ProviderViewModel
import dev.tessera.app.ui.share.QrContent
import dev.tessera.app.ui.share.qrCode
import dev.tessera.core.ImportLink
import dev.tessera.core.RestFetcher
import dev.tessera.core.Secret
import dev.tessera.core.ai.AiClient
import dev.tessera.core.ai.AiConnection
import dev.tessera.core.ai.AiProvider
import dev.tessera.core.ai.ChatGptSession
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.File

/** Walks through the app. The pictures end up in `app/build/screens`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-night-xhdpi")
class AppScreensTest {
    @get:Rule(order = 0) val phone = PhoneRule()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()
    private val output = File("build/screens").apply { mkdirs() }
    private val model by lazy { ViewModelProvider(rule.activity)[AppViewModel::class.java] }
    private val graph get() = RuntimeEnvironment.getApplication().graph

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
        rule.waitUntil(30_000) { rule.onAllNodesWithText(text, substring).fetchSemanticsNodes().isNotEmpty() }

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun json(): SemanticsNodeInteraction = rule.onNodeWithContentDescription("Template JSON")

    private fun jsonText() = json().fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)!!.text

    /** Sheets and dialogs live in windows of their own, which cannot be captured, so this shows what is in them. */
    private fun show(fontScale: Float = 1f, padding: Int = 24, content: @Composable () -> Unit) {
        rule.runOnUiThread {
            rule.activity.setContent {
                TesseraTheme {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                                Box(Modifier.padding(vertical = padding.dp)) { content() }
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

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
        rule.onNodeWithText("Start with an example").performClick()
        waitForText("Works offline")
        rule.onNodeWithText("Style").performClick()
        rule.onNodeWithText("Light").performClick()
        rule.onNodeWithContentDescription("Blue").performClick()
        rule.onNodeWithText("Mono").performClick()
        capture("editor-style")
        rule.onNodeWithText("JSON").performClick()
        assertTrue(jsonText(), listOf("\"mode\": \"light\"", "\"accent\": \"#2563EB\"", "\"font\": \"mono\"").all { it in jsonText() })
    }

    @Test fun settingsOpenOnTopAndBackReturnsToTheSamePlace() {
        waitForText("Gold")
        graph.settings.setGalleryUrl("")
        rule.onNodeWithText("Community gallery").performClick()
        waitForText("Open settings")
        capture("community-none")
        rule.onNodeWithText("Open settings").performClick()
        waitForText("AI providers")
        capture("settings")
        rule.onNodeWithText("OpenCode Go").performClick()
        waitForText("OpenCode means Go for coding agents", substring = true)
        capture("provider-go")
        back()
        rule.onNodeWithText("Gemini").performClick()
        waitForText("Get a key")
        assertTrue("Keys stay out of screenshots", isSecure())
        capture("provider-new")

        rule.activityRule.scenario.recreate()
        waitForText("Get a key")
        back()
        waitForText("AI providers")
        assertTrue(!isSecure())
        back()
        waitForText("Open settings")
        back()
        waitForText("Presets")
        assertTrue("Nothing is left for Back to do, so Android takes over", !rule.activity.onBackPressedDispatcher.hasEnabledCallbacks())
    }

    @Test fun settingsOverTheEditorKeepUnsavedWork() {
        waitForText("Daily deck")
        rule.onNodeWithText("Daily deck").performClick()
        waitForText("Works offline")
        val changed = jsonText().replace("\"name\": \"Daily deck\"", "\"name\": \"My deck\"")
        json().performTextReplacement(changed)
        rule.onNodeWithText("More").performClick()
        waitForText("Change with AI")
        // The text field in the sheet never lets the test come to rest, so time is moved by hand while it is open.
        rule.mainClock.autoAdvance = false
        fun advanceTo(text: String) = rule.waitUntil(30_000) {
            rule.mainClock.advanceTimeBy(100)
            rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Change with AI").performClick()
        advanceTo("Set up AI")
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Set up AI").performClick()
        advanceTo("AI providers")
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Set up AI").assertDoesNotExist()
        assertEquals(changed, model.draft!!.json)
    }

    @Test fun theKeyPageOfTheEditorStaysOutOfScreenshots() {
        waitForText("Daily deck")
        rule.onNodeWithText("Daily deck").performClick()
        waitForText("Works offline")
        assertTrue(!isSecure())
        rule.runOnUiThread { model.data.open(DataPage.Key("tea", "api.example.com", "tea_key")) }
        rule.waitForIdle()
        assertTrue(isSecure())
        rule.runOnUiThread { model.data.back() }
        rule.waitForIdle()
        assertTrue(!isSecure())
    }

    private fun isSecure() = rule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    @Test fun aBackGestureCanBeTakenBack() {
        rule.onNodeWithContentDescription("Settings").performClick()
        waitForText("AI providers")
        fun gesture(action: (OnBackPressedDispatcher) -> Unit) =
            rule.runOnUiThread { action(rule.activity.onBackPressedDispatcher) }
        fun at(progress: Float) = BackEventCompat(0f, 0f, progress, BackEventCompat.EDGE_LEFT)

        gesture { it.dispatchOnBackStarted(at(0f)); it.dispatchOnBackProgressed(at(0.5f)) }
        rule.waitForIdle()
        rule.onNodeWithText("New widget").assertIsDisplayed()
        capture("back-halfway")
        gesture { it.dispatchOnBackCancelled() }
        rule.waitForIdle()
        rule.onNodeWithText("AI providers").assertIsDisplayed()
        rule.onNodeWithText("New widget").assertDoesNotExist()

        gesture { it.dispatchOnBackStarted(at(0f)); it.dispatchOnBackProgressed(at(0.5f)) }
        rule.waitForIdle()
        back()
        rule.onNodeWithText("New widget").assertIsDisplayed()
        rule.onNodeWithText("AI providers").assertDoesNotExist()
    }

    @Test fun aLinkFromOutsideFillsTheImportDialogAndTheWayBackFromSigningInChangesNothing() {
        rule.onNodeWithContentDescription("Settings").performClick()
        waitForText("AI providers")
        arrive("tessera://signed-in?data=e30")
        rule.onNodeWithText("AI providers").assertIsDisplayed()
        assertNull(model.importText)

        val tea = """{ "name": "Tea", "layout": { "type": "text", "text": "Drink tea" } }"""
        arrive(ImportLink.create(tea))
        assertEquals(tea, model.importText)
        assertNull("Nothing opens by itself", model.draft)
        // The dialog holds a text field, which never lets the test come to rest.
        rule.runOnUiThread { model.importText = null }
    }

    /** A link that is opened while the app is already running. */
    private fun arrive(link: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link))
        rule.runOnUiThread { ReflectionHelpers.callInstanceMethod<Any>(rule.activity, "onNewIntent", ClassParameter.from(Intent::class.java, intent)) }
    }

    @Test fun showsWhatIsInTheSheetsAndDialogs() {
        show { NewWidgetChoices({}, {}, {}, {}) }
        capture("new-widget")
        show { Box(Modifier.padding(horizontal = 24.dp)) { QrContent(qrCode(ImportLink.create(preset("02-gold.json")))) } }
        capture("qr")
        show { Box(Modifier.padding(horizontal = 24.dp)) { QrContent(null) } }
        rule.onNodeWithText("Share the link instead.", substring = true).assertIsDisplayed()
    }

    private fun preset(name: String) = RuntimeEnvironment.getApplication().assets.open("presets/$name").bufferedReader().use { it.readText() }

    private var answer: () -> Pair<Int, String> = { 200 to "{}" }
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val (code, body) = answer()
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("").body(body.toResponseBody()).build()
    }.build()

    @Test fun describesAWidget() {
        val ai = AiViewModel(graph.aiAccounts, AiClient(http), RestFetcher(http), SavedStateHandle())
        show { AiSheetContent(ai, current = null, onOpenSettings = {}) }
        waitForText("Set up AI")
        capture("ai-no-provider")
        show(fontScale = 1.7f) { AiSheetContent(ai, current = null, onOpenSettings = {}) }
        waitForText("Set up AI")
        capture("ai-large-font")
        show { AiSheetContent(ai, current = null, onOpenSettings = {}) }

        runBlocking { graph.aiAccounts.save(AiConnection(AiProvider.GEMINI, "not-a-real-key", "gemini-flash-latest")) }
        waitForText("Write the widget")
        rule.onNodeWithText("Write the widget").assertIsNotEnabled()
        rule.onNodeWithText("My next three meetings").performClick()
        assertEquals("My next three meetings", ai.request)
        rule.runOnUiThread { ai.describe("The price of tea from https://api.example.com/tea") }
        waitForText("Look up api.example.com first?")
        capture("ai-lookup")
        answer = { 402 to """{ "error": { "message": "No credit" } }""" }
        rule.onNodeWithText("Write the widget").performScrollTo().performClick()
        waitForText("Open aistudio.google.com")
        rule.onNodeWithText("Use another AI app").performScrollTo().performClick()
        rule.onNodeWithText("Copy prompt").performScrollTo().performClick()
        rule.onNodeWithText("Prompt copied").assertIsDisplayed()
        capture("ai-error")

        rule.onNodeWithText("Change").performScrollTo().performClick()
        rule.onNodeWithText("Other models and providers").performClick()
        runBlocking {
            graph.aiAccounts.save(AiConnection(AiProvider.CHATGPT, ChatGptSession("ada@example.com").encode(), "gpt-6.2-sol"))
        }
        waitForText("Using ChatGPT plan")
        rule.onNodeWithText("Open aistudio.google.com").assertDoesNotExist()
        capture("ai-chatgpt")
    }

    @Test fun picksAModelFromTheListOfTheProvider() {
        val page = ProviderViewModel(AiProvider.ANTHROPIC, graph.aiAccounts, AiClient(http))
        answer = { 200 to """{ "data": [{ "id": "claude-a", "display_name": "Claude A" }, { "id": "claude-b", "display_name": "Claude B" }] }""" }
        show { ProviderScreen(AiProvider.ANTHROPIC, onBack = {}, page) }
        waitForText("Choose")
        rule.onNodeWithText("Choose").assertIsNotEnabled()
        rule.runOnUiThread { page.key = "not-a-real-key" }
        rule.onNodeWithText("Choose").performClick()
        waitForText("Claude B")
        rule.onNodeWithText("Claude B").performClick()
        rule.onNodeWithText("claude-b").assertIsDisplayed()
        rule.onNodeWithText("Choose a model").assertDoesNotExist()
        assertEquals("•".repeat(14), rule.onNodeWithText("Key").fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        answer = { 200 to """{ "content": [{ "type": "text", "text": "Hello." }], "stop_reason": "end_turn" }""" }
        rule.onNodeWithText("Test").performClick()
        waitForText("It works. claude-b answered.")
        rule.onNodeWithText("Save").performClick()
        waitForText("A key is saved on this phone.")
        capture("provider-tested")
    }

    @Test fun showsTheProvidersThatAreSetUp() {
        runBlocking {
            graph.aiAccounts.save(AiConnection(AiProvider.ANTHROPIC, "not-a-real-key", "claude-opus-5-6"))
            graph.aiAccounts.save(AiConnection(AiProvider.CHATGPT, ChatGptSession("ada@example.com").encode(), "gpt-6.2-sol"))
            graph.vault.save(Secret("weather_key", "api.weather.example", "not-a-real-key"))
        }
        rule.onNodeWithContentDescription("Settings").performClick()
        waitForText("In use")
        capture("settings-set-up")
        rule.onNodeWithText("Anthropic").performClick()
        waitForText("A key is saved on this phone.")
        capture("provider-saved")
        back()
        rule.onNodeWithText("ChatGPT plan").performClick()
        waitForText("You're using your ChatGPT plan")
        rule.onNodeWithText("Got it").performClick()
        waitForText("Signed in as ada@example.com")
        capture("provider-chatgpt")
        back()
        rule.onNodeWithText("Keys for templates").performScrollTo().performClick()
        waitForText("Only for api.weather.example")
        capture("keys")
        back()
        rule.onNodeWithText("Open-source licences").performScrollTo()
        capture("settings-end")
        rule.onNodeWithText("Open-source licences").performClick()
        waitForText("ZXing Android Embedded")
        capture("licences")
    }

    @Test @Config(qualifiers = "w320dp-h568dp-notnight-xhdpi")
    fun looksRightOnASmallPhoneInTheLight() {
        waitForText("Gold")
        capture("small-home")
        rule.onNodeWithContentDescription("Settings").performClick()
        waitForText("AI providers")
        rule.onNodeWithText("Azure Foundry").performScrollTo().performClick()
        waitForText("Deployment")
        capture("small-azure")
        back()
        rule.onNodeWithText("ChatGPT plan").performScrollTo().performClick()
        waitForText("Continue with ChatGPT")
        capture("small-chatgpt")
        show { NewWidgetChoices({}, {}, {}, {}) }
        capture("small-new-widget")
    }

    @Test fun picksAWidgetFromTheCommunityGallery() {
        val entries = listOf("02-gold.json" to "Ada", "05-service-status.json" to "Grace", "01-daily-deck.json" to null).joinToString { (name, author) ->
            """{ ${if (author == null) "" else "\"author\": \"$author\", "}"template": ${preset(name)} }"""
        }
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{ "schema": 1, "widgets": [$entries] }"""))
            graph.settings.setGalleryUrl(server.url("/index.json").toString())
            rule.onNodeWithText("Community gallery").performClick()
            waitForText("By Ada")
            capture("community")
            rule.onNodeWithText("Gold").performClick()
            waitForText("Sample data. Connects to api.coingecko.com")
            assertEquals("Only the gallery itself was downloaded", 1, server.requestCount)
            assertNull("It is not saved yet", model.draft!!.savedId)
            rule.onNodeWithContentDescription("Back").performClick()
            waitForText("By Ada")
            assertEquals("Coming back does not load it again", 1, server.requestCount)
        }
    }
}
