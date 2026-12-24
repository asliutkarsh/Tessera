package dev.tessera.app

import android.Manifest
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Window
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import dev.tessera.app.ui.AlertTest
import dev.tessera.app.ui.AppViewModel
import dev.tessera.app.ui.DataPage
import dev.tessera.app.ui.KeyUse
import dev.tessera.app.ui.MainActivity
import dev.tessera.app.ui.SourceKind
import dev.tessera.app.ui.stepsNote
import dev.tessera.core.CounterSource
import dev.tessera.core.JsonNode
import dev.tessera.core.MetricCard
import dev.tessera.core.RenderedCard
import dev.tessera.core.RestFetcher
import dev.tessera.core.Secret
import dev.tessera.core.TextCard
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Picks values out of responses in the editor. The pictures end up in `app/build/screens`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-night-xhdpi")
class EditorDataTest {
    @get:Rule(order = 0) val phone = PhoneRule()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()
    private val output = File("build/screens").apply { mkdirs() }
    private val model by lazy { ViewModelProvider(rule.activity)[AppViewModel::class.java] }
    private val requests = CopyOnWriteArrayList<Request>()
    private var respond: (Request) -> Pair<Int, String> = { 200 to FUND }

    @Before fun setUp() {
        // The app only talks to https:// addresses, so its answers are made up here instead of by a server.
        RestFetcher::class.java.getDeclaredField("client").apply { isAccessible = true }.set(
            RuntimeEnvironment.getApplication().graph.fetcher,
            OkHttpClient.Builder().addInterceptor { chain ->
                requests += chain.request()
                val (code, body) = respond(chain.request())
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("").body(body.toResponseBody()).build()
            }.build(),
        )
    }

    /** A sheet has a [window] of its own. */
    private fun capture(name: String, window: () -> Window = { rule.activity.window }) {
        // The previews are composed off the main thread, so give them a moment to arrive.
        repeat(10) { Thread.sleep(60); rule.waitForIdle() }
        rule.runOnUiThread {
            val view = window().decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(window(), bitmap, {}, Handler(Looper.getMainLooper()))
            File(output, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun waitForText(text: String) = rule.waitUntil(30_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun click(text: String) {
        waitForText(text)
        rule.onNodeWithText(text).performClick()
    }

    private fun openDataTab(json: String) {
        rule.runOnUiThread { model.import(json) }
        click("Data")
    }

    @Test fun looks() {
        openDataTab(MIXED)
        waitForText("Add data")
        capture("data-tab")
        click("Add data")
        capture("data-kinds")
        SourceKind.entries.forEach { kind ->
            click(kind.title)
            if (kind == SourceKind.API) click("Use a key")
            capture("data-form-${kind.name.lowercase()}")
            rule.onNodeWithContentDescription("Back").performClick()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-notnight-xhdpi", fontScale = 1.5f)
    fun looksSmall() {
        openDataTab(MIXED)
        waitForText("Add data")
        capture("data-tab-small")
        click("Add data")
        capture("data-kinds-small")
        click("Counter")
        capture("data-form-counter-small")
        rule.onNodeWithContentDescription("Back").performClick()
        click("Web API")
        click("Use a key")
        capture("data-form-api-small")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        click("fund")
        click("Fetch")
        click("data")
        click("Item 1")
        capture("data-tree-small")
        click("91.4820")
        waitForText("Main value")
        capture("data-sheet-small") { ShadowDialog.getLatestDialog().window!! }
    }

    private fun onUi(block: () -> Unit) = rule.runOnUiThread(block)

    private fun waitFor(condition: () -> Boolean) = rule.waitUntil(30_000) { rule.waitForIdle(); condition() }

    private fun json() = model.draft!!.json

    private fun previewValue() = (model.preview.value?.card as? RenderedCard.Metric)?.value

    private fun lookUp(form: DataPage.Form) {
        onUi { model.data.open(form) }
        onUi { model.data.add(form) }
        waitFor { !model.data.isWorking }
    }

    /** The value that the tree shows with this name, once it is there. */
    private fun node(label: String): JsonNode {
        val tree = (model.data.page as DataPage.Opened).tree
        waitFor { tree.rows.any { it.node.label == label } }
        return tree.rows.first { it.node.label == label }.node
    }

    @Test fun `an address becomes a value on the widget, and undo takes both back`() {
        onUi { model.openNew() }
        val before = json()
        click("Data")
        lookUp(DataPage.Form(SourceKind.API, "api.mfapi.in/mf/122639"))
        assertEquals("https://api.mfapi.in/mf/122639", requests.single().url.toString())
        waitForText("Tap a value to show it on the widget.")
        capture("data-tree")

        click("data")
        click("Item 1")
        capture("data-tree-open")
        click("91.4820")
        waitForText("Main value")
        rule.onNodeWithText("Alert me when…").assertExists()
        capture("data-sheet") { ShadowDialog.getLatestDialog().window!! }
        rule.onNodeWithText("Main value").performClick()
        waitFor { previewValue().orEmpty().startsWith("91.48") }
        capture("data-tree-picked")

        rule.onNodeWithContentDescription("Undo").performClick()
        waitFor { previewValue() == "72%" }
        rule.onNodeWithContentDescription("Undo").performClick()
        assertEquals(before, json())
        assertEquals("The source is gone, so its page closes", DataPage.Sources, model.data.page)
        assertFalse(model.canUndo)
        assertEquals("Only pressing a button fetches", 1, requests.size)
    }

    @Test fun `an address that does not work adds nothing and keeps what was typed`() {
        respond = { 404 to "" }
        onUi { model.openNew() }
        val before = json()
        click("Data")
        lookUp(DataPage.Form(SourceKind.API, "https://api.example.com/typo"))
        val form = model.data.page as DataPage.Form
        assertEquals("https://api.example.com/typo" to "There is nothing at this address", form.text to form.problem)
        capture("data-form-failed")
        lookUp(form.copy(text = "http://api.example.com"))
        assertEquals("Only https:// addresses are allowed", (model.data.page as DataPage.Form).problem)
        assertEquals(1, requests.size)
        assertEquals(before, json())
    }

    @Test fun `a key goes to the vault and to the service, but not into the template`() {
        onUi { model.openNew() }
        val form = DataPage.Form(SourceKind.API, "https://api.example.com/me?limit=5", key = KeyUse(name = "Authorization", value = " s3cret "))
        lookUp(form)
        assertEquals("Bearer s3cret", requests.single().header("Authorization"))
        assertFalse("s3cret" in json())
        val vault = rule.activity.graph.vault
        val saved = runBlocking { vault.secrets.first() }.single()
        assertEquals("api.example.com", saved.host)
        assertTrue(json(), "Bearer {{ secret.${saved.name} }}" in json())

        lookUp(form.copy(key = KeyUse(inAddress = true, name = "limit")))
        assertEquals("An empty field uses the key that is already there", "https://api.example.com/me?limit=s3cret", requests.last().url.toString())
        assertFalse("s3cret" in json())
    }

    @Test fun `opening someone else's template and looking around fetches nothing`() {
        openDataTab(MIXED)
        click("fund")
        waitForText("Fetch it once to see what it returns. Tap a value to show it on the widget.")
        rule.onNodeWithContentDescription("Back").performClick()
        click("news")
        rule.waitForIdle()
        assertTrue(requests.isEmpty())
        rule.onNodeWithContentDescription("Back").performClick()
        click("fund")
        click("Fetch")
        waitForText("Updated just now")
        assertEquals("One source at a time", listOf("api.mfapi.in"), requests.map { it.url.host })
    }

    @Test fun `a missing key is asked for, and never replaces one that another service uses`() {
        val vault = rule.activity.graph.vault
        runBlocking { vault.save(Secret("shop", "api.other.example", "theirs")) }
        openDataTab(MIXED)
        click("Add key")
        val page = model.data.page as DataPage.Key
        assertEquals("api.shop.example" to "shop", page.host to page.secret)
        capture("data-key")
        onUi { model.data.saveKey(page.copy(value = "mine")) }
        waitFor { model.data.page == DataPage.Sources }
        assertEquals("theirs", runBlocking { vault.find("shop") }?.value)
        val added = runBlocking { vault.secrets.first() }.single { it.host == "api.shop.example" }
        assertTrue(json(), "{{ secret.${added.name} }}" in json())
        waitFor { model.data.missingKeys(model.validTemplate()!!, model.data.keys.value.orEmpty()).isEmpty() }
    }

    @Test fun `a value goes to the card that the preview shows`() {
        openDataTab(
            """{ "name": "Two", "sources": { "tasks": { "type": "static", "data": { "open": [{ "title": "Post" }, { "title": "Bank" }] } } },
                "layout": { "type": "deck", "cards": [{ "type": "text", "text": "one" }, { "type": "text", "text": "two" }] } }""",
        )
        onUi { model.turnPage() }
        click("tasks")
        waitForText("Use all")
        rule.onNodeWithContentDescription("Use all of open").performClick()
        waitForText("Show it on card 2 of 2 as")
        rule.onNodeWithText("List").performClick()
        waitFor { (model.preview.value?.card as? RenderedCard.Rows)?.rows?.map { it.title } == listOf("Post", "Bank") }
        assertEquals("one", (model.validTemplate()!!.cards.first() as TextCard).text)
        capture("data-deck")
    }

    @Test fun `saving asks once for what a widget needs, and saves whatever the answer is`() {
        openDataTab("""{ "name": "Walk", "sources": { "walk": { "type": "steps" } }, "layout": { "type": "metric", "label": "Steps", "value": "{{ ${'$'}walk.value }}" } }""")
        click("Save")
        waitForText("Physical activity, to count your steps")
        assertNull(model.draft!!.savedId)
        capture("data-permission") { ShadowDialog.getLatestDialog().window!! }
        rule.onNodeWithText("Not now").performClick()
        waitFor { model.draft!!.savedId != null }
        onUi { model.edit(json().replace("Steps", "Today")) }
        waitFor { rule.onAllNodesWithText("Save").fetchSemanticsNodes().isNotEmpty() }
        click("Save")
        waitFor { !model.draft!!.changed }
        assertNull(model.access.request)
        rule.onNodeWithText("Allow").assertExists()
    }

    @Test fun `what is allowed is read at once, and the web is only asked for a saved widget`() {
        val phone = shadowOf(RuntimeEnvironment.getApplication())
        fun allowSteps() {
            onUi { model.access.ask(model.validTemplate()!!, explain = true) }
            phone.grantPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
            onUi { model.access.answered() }
        }
        openDataTab(MIXED)
        waitFor { model.preview.value != null }
        assertFalse("walk" in model.preview.value!!.errors)
        allowSteps()
        // This phone has no step counter, and saying so takes a look at it.
        waitFor { "walk" in model.preview.value!!.errors }
        assertTrue("Nobody pressed Fetch", requests.isEmpty())

        onUi { model.save() }
        waitFor { requests.size == 2 }
        phone.denyPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        allowSteps()
        waitFor { requests.size == 4 }
    }

    @Test fun `removing data that is in use asks first, and undo brings it back`() {
        openDataTab(MIXED)
        val before = json()
        click("fund")
        click("Remove")
        waitForText("It is used by the card and an alert. What depends on it goes too, and Undo brings everything back.")
        capture("data-remove") { ShadowDialog.getLatestDialog().window!! }
        click("Keep it")
        assertEquals(before, json())
        click("Remove")
        waitForText("Keep it")
        rule.onAllNodesWithText("Remove").onLast().performClick()
        waitFor { model.data.page == DataPage.Sources }
        assertFalse("fund" in model.validTemplate()!!.sources)
        onUi { model.undo() }
        assertEquals(before, json())
        onUi { model.data.remove("news") }
        assertFalse("Nothing shows it, so there is nothing to ask", "news" in model.validTemplate()!!.sources)
    }

    @Test fun `only versions of Android that hide steps from the background get a note about it`() {
        assertEquals(listOf(28, 29, 30), (26..36).filter { stepsNote(it) != null })
    }

    @Test fun `an alert is written, asked for and removed`() {
        onUi { model.openNew() }
        click("Data")
        lookUp(DataPage.Form(SourceKind.API, "https://api.example.com/price").also { respond = { 200 to """{"price":100}""" } })
        val alert = DataPage.NewAlert(node("price"), AlertTest.BELOW)
        onUi { model.data.open(alert) }
        capture("data-alert")
        onUi { model.data.addAlert(alert.copy(limit = "90,5")) }
        assertEquals("Write a number, such as 90000 or 1.5", (model.data.page as DataPage.NewAlert).problem)
        onUi { model.data.addAlert(alert.copy(limit = "-90.5")) }
        val template = model.validTemplate()!!
        assertTrue(template.alerts.single().condition, template.alerts.single().condition.endsWith(".price < -90.5"))
        rule.waitForIdle()
        assertTrue(model.access.request!!.isOpen)
        onUi { model.access.answered(); model.data.back() }
        waitForText("price is below -90.5…")
        rule.onNodeWithText("Remove").performScrollTo().performClick()
        assertTrue(model.validTemplate()!!.alerts.isEmpty())
    }

    @Test fun `a counter can be added, corrected and counted from the widget`() {
        onUi { model.openNew() }
        click("Data")
        lookUp(DataPage.Form(SourceKind.COUNTER, "Glasses of water", goal = "8"))
        val name = (model.data.page as DataPage.Opened).name
        val counter = model.validTemplate()!!.sources.getValue(name) as CounterSource
        onUi { model.data.correct(counter, from = 0.0, to = 3.0) }
        waitForText("Count now: 3 of 8")
        onUi { model.data.correct(counter, from = 3.0, to = 2.0) }
        waitForText("Count now: 2 of 8")
        click("Add −1 and +1 buttons to the widget")
        capture("data-counter")
        assertEquals(listOf("add:$name:-1", "add:$name"), (model.validTemplate()!!.cards.single() as MetricCard).buttons.map { it.tap })
    }

    @Test fun `typing is one step to undo, and so is dragging a slider`() {
        onUi { model.openNew() }
        val start = json()
        val theme = model.validTemplate()!!.theme
        onUi {
            (1..5).forEach { model.edit(json().replaceFirst("Progress", "Progress$it")) }
            (10..20).forEach { model.setTheme(theme.copy(radius = it)) }
        }
        onUi { model.undo() }
        assertTrue("Progress54321" in json())
        onUi { model.undo() }
        assertEquals(start, json())
        assertFalse(model.canUndo)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-notnight-xhdpi")
    fun `there is room to type on a small phone`() {
        openDataTab(MIXED)
        showKeyboard()
        capture("keyboard-data")
        onUi { model.data.open(DataPage.Form(SourceKind.API, "https://api.example.com/prices", key = KeyUse())) }
        capture("keyboard-form")
        onUi { model.data.reset() }
        click("water")
        capture("keyboard-counter")
        showKeyboard(height = 0)
        rule.onNodeWithContentDescription("Back").performClick()
        click("JSON")
        showKeyboard()
        capture("keyboard-json")
        val field = rule.onNodeWithContentDescription("Template JSON").getUnclippedBoundsInRoot()
        assertTrue("$field", field.bottom - field.top > 180.dp)
    }

    private fun showKeyboard(height: Int = 560) = onUi {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, height))
            .setVisible(WindowInsetsCompat.Type.ime(), height > 0)
            .build()
        ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, insets)
    }

    private companion object {
        const val FUND = """{"meta":{"fund_house":"Example","scheme_name":"Example Flexi Cap"},"data":[{"date":"22-12-2026","nav":"91.4820"},{"date":"21-12-2026","nav":"90.1"}]}"""

        val MIXED = """
            {
              "name": "Mixed",
              "sources": {
                "fund": { "type": "rest", "url": "https://api.mfapi.in/mf/122639" },
                "news": { "type": "feed", "url": "https://example.com/feed.xml" },
                "water": { "type": "counter", "id": "water", "goal": 8 },
                "walk": { "type": "steps" },
                "shop": { "type": "rest", "url": "https://api.shop.example/orders", "headers": { "X-Api-Key": "{{ secret.shop }}" } }
              },
              "alerts": [{ "when": "${'$'}fund.data[0].nav < 90", "message": "nav is below 90: {{ ${'$'}fund.data[0].nav }}" }],
              "layout": { "type": "metric", "label": "Fund", "value": "{{ ${'$'}fund.data[0].nav }}", "caption": "Yesterday" }
            }
        """.trimIndent()
    }
}
