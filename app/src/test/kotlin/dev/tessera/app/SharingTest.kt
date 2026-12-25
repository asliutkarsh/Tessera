package dev.tessera.app

import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import dev.tessera.app.data.motionOf
import dev.tessera.app.ui.AccessAsker
import dev.tessera.app.ui.CommunityModel
import dev.tessera.app.ui.CommunityScreen
import dev.tessera.app.ui.Gallery
import dev.tessera.app.ui.MainActivity
import dev.tessera.app.ui.MakerModel
import dev.tessera.app.ui.ReceivedWidget
import dev.tessera.app.ui.ShareChoices
import dev.tessera.app.ui.Shared
import dev.tessera.app.ui.Subject
import dev.tessera.app.ui.TesseraTheme
import dev.tessera.app.ui.settings.FilesSection
import dev.tessera.core.share.ShareLink
import dev.tessera.core.share.SharedWidget
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Widgets on their way to other people and back. The pictures end up in `app/build/screens`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-notnight-xhdpi")
class SharingTest {
    @get:Rule(order = 0) val phone = PhoneRule()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()
    private val output = File("build/screens").apply { mkdirs() }
    private val model by lazy { ViewModelProvider(rule.activity)[MakerModel::class.java] }
    private val graph get() = RuntimeEnvironment.getApplication().graph
    private val gallery by lazy { Gallery(RuntimeEnvironment.getApplication()) }

    private fun capture(name: String) {
        repeat(12) { Thread.sleep(80); rule.waitForIdle() }
        rule.runOnUiThread {
            val window = rule.activity.window
            val bitmap = Bitmap.createBitmap(window.decorView.width, window.decorView.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(window, bitmap, {}, Handler(Looper.getMainLooper()))
            File(output, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /** The app gets no turn on its main thread while only the condition is looked at again and again. */
    private fun waitFor(condition: () -> Boolean) = rule.waitUntil(30_000) { rule.waitForIdle(); condition() }

    private fun waitForText(text: String, substring: Boolean = false) =
        waitFor { rule.onAllNodesWithText(text, substring).fetchSemanticsNodes().isNotEmpty() }

    private fun show(content: @Composable () -> Unit) = rule.runOnUiThread { rule.activity.setContent { TesseraTheme(content) } }

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun send(intent: Intent) = rule.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(rule.activity, intent) }

    private fun saved() = runBlocking { graph.store.widgets.first() }

    private val price = """{ "name": "Coin", "size": [360, 170], "background": "#1F2A55",
        "data": { "coin": { "type": "rest", "url": "https://prices.invalid/coin", "headers": { "X-Key": "hidden" }, "sample": { "price": 42 } }, "w": { "type": "weather", "place": "Pune, India" }, "note": { "type": "text" } },
        "draw": [{ "type": "text", "x": 30, "y": 100, "text": "{coin.price} €", "size": 60, "weight": 800, "fill": "#FFD166" }, { "type": "text", "x": 30, "y": 140, "text": "{note.value} in {w.place}", "size": 14, "fill": "#FFFFFF" }],
        "taps": [{ "area": [0, 0, 180, 170], "do": "refresh", "label": "Refresh" }, { "area": [180, 0, 90, 170], "do": "edit:note", "label": "Write" }, { "area": [270, 0, 90, 170], "do": "https://coins.example/", "label": "More" }] }"""

    /** Whether anything was asked of the network for it, which here can only go wrong. */
    private fun wasRead(json: String) = runBlocking { graph.store.contents(null, motionOf(json)!!).first().errors.isNotEmpty() }

    @Test fun `a link opens as something to look at, and is one of the user's only when it is kept`() {
        waitForText("What should your widget show?")
        rule.onNodeWithContentDescription("Settings").performClick()
        waitForText("AI providers")
        send(Intent(Intent.ACTION_VIEW, Uri.parse(ShareLink.address(ShareLink.pack(price)))))
        waitForText("Keep it")
        rule.onNodeWithText("Once you keep it, it reads the weather in Pune, India from Open-Meteo and data from prices.invalid.").assertIsDisplayed()
        rule.onNodeWithText("A tap on it can open coins.example.").assertIsDisplayed()
        waitFor { rule.onAllNodes(hasContentDescription("Refresh")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Refresh").performClick()
        rule.onNodeWithContentDescription("Write").performClick()
        waitForText("Keep the widget first. Then you can fill in what belongs here.")
        capture("received")
        assertTrue(saved().isEmpty())
        assertTrue("nothing was read", !wasRead(model.drawing.value!!))
        rule.onNodeWithText("Keep it").performScrollTo().performClick()
        waitForText("Change place")
        val json = saved().single().json
        assertTrue(json, "hidden" !in json)
        waitFor { wasRead(json) }
        back()
        waitForText("Yours")
        rule.onAllNodesWithText("AI providers").assertCountEquals(0)
    }

    @Test fun `a widget of somebody else shows nothing of this phone before it is kept`() {
        val phone = """{ "name": "Phone", "size": [170, 170], "data": { "phone": { "type": "device" }, "note": { "type": "text" } }, "draw": [{ "type": "circle", "cx": 85, "cy": 85, "r": 40, "fill": "#FFCC00" }],
            "taps": [{ "do": "refresh", "label": "Its name is {phone.model}" }] }"""
        val names = hasContentDescription("Its name is", substring = true)
        fun name(): String = rule.onAllNodes(names).also { all -> waitFor { all.fetchSemanticsNodes().isNotEmpty() } }.onFirst().fetchSemanticsNode().config[SemanticsProperties.ContentDescription].first()
        waitForText("What should your widget show?")
        // The app knows the answer already, from a widget of its own.
        val own = runBlocking { graph.store.add(phone) }
        rule.runOnUiThread { model.open(Subject(own)) }
        val real = "Its name is ${android.os.Build.MODEL}"
        waitFor { name() == real }
        send(Intent(Intent.ACTION_VIEW, Uri.parse(ShareLink.address(ShareLink.pack(phone)))))
        waitForText("Keep it")
        repeat(5) { Thread.sleep(100); rule.waitForIdle() }
        assertNotEquals(real, name())
        rule.onNodeWithText("Keep it").performScrollTo().performClick()
        waitFor { name() == real }
    }

    @Test fun `links and files that cannot be opened say why`() {
        waitForText("What should your widget show?")
        val resolver = shadowOf(rule.activity.contentResolver)
        fun file(name: String, content: String) = Uri.parse("content://files/$name").also { resolver.registerInputStream(it, ByteArrayInputStream(content.toByteArray())) }
        val packed = ShareLink.pack(price)
        listOf(
            Intent(Intent.ACTION_VIEW, Uri.parse(ShareLink.address(packed.take(80)))) to "The link is damaged",
            Intent(Intent.ACTION_VIEW, Uri.parse("tessera://w?d=")) to "The link is damaged",
            Intent(Intent.ACTION_VIEW, Uri.parse("tessera://w?d=" + ShareLink.pack(price.replace("weather", "smell")))) to "needs a newer version",
            Intent(Intent.ACTION_VIEW, Uri.parse("tessera://w?d=" + ShareLink.pack(price.replace("coins.example/", "coins.example/{note.value}")))) to "would pass on something",
            Intent(Intent.ACTION_VIEW, file("a.json", "{}")) to "There is no widget in this file",
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, file("b.zip", "PK...")) to "looks like a backup",
            Intent(Intent.ACTION_VIEW, Uri.parse("content://files/missing.json").also { resolver.registerInputStreamSupplier(it) { throw SecurityException() } }) to "could not be opened",
        ).forEach { (intent, reason) ->
            send(intent)
            waitForText(reason, substring = true)
            rule.onNodeWithText("Close").performClick()
            rule.onAllNodesWithText("This widget cannot be opened").assertCountEquals(0)
        }
        send(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, file("c.json", price)))
        waitForText("Keep it")
        back()
        waitForText("What should your widget show?")
        send(Intent(Intent.ACTION_VIEW, Uri.parse("tessera://w?d=$packed")).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
        rule.waitForIdle()
        rule.onAllNodesWithText("Keep it").assertCountEquals(0)
        send(Intent(Intent.ACTION_VIEW, Uri.parse("tessera://w?d=$packed")))
        waitForText("Keep it")
    }

    @Test fun `what others get is said before it is sent`() {
        val cookie = gallery.json("cookie-clock")!!
        val weather = gallery.json("mumbai")!!
        show { ShareChoices(weather, canPublish = true) {} }
        waitForText("They can also see what it reads", substring = true)
        show { Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow), Alignment.BottomCenter) { ShareChoices(weather, canPublish = true) {} } }
        capture("share")
        rule.onNodeWithText("Send a link").performClick()
        var sent: Intent? = null
        waitFor { shadowOf(rule.activity).nextStartedActivity?.also { sent = it } != null }
        val message = sent!!.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        val text = message.getStringExtra(Intent.EXTRA_TEXT)!!
        assertEquals("text/plain", message.type)
        val packed = text.substringAfter("https://tessera-5hf.pages.dev/w/#")
        assertEquals((SharedWidget.open(weather) as SharedWidget).json, ShareLink.unpack(packed))

        rule.onNodeWithText("Publish to the community").performClick()
        waitFor { shadowOf(rule.activity).nextStartedActivity?.also { sent = it } != null }
        assertEquals("github.com", sent!!.data!!.host)
        assertEquals("https://tessera-5hf.pages.dev/w/#$packed", sent!!.data!!.getQueryParameter("link"))

        show { ShareChoices(cookie, canPublish = false) {} }
        rule.onAllNodesWithText("Publish to the community").assertCountEquals(0)
        rule.onAllNodesWithText("They can also see what it reads", substring = true).assertCountEquals(0)
        show { ShareChoices(price.replace("invalid/coin", "invalid/coin?token=1"), canPublish = true) {} }
        waitForText("seems to have a key or a name in it", substring = true)
        rule.onAllNodesWithText("Send a link").assertCountEquals(0)
    }

    @Test fun `a widget that is too large for a link goes as a file`() {
        val random = java.util.Random(1)
        val large = price.replace("\"draw\": [", "\"draw\": [ { \"type\": \"path\", \"fill\": \"#FFFFFF\", \"d\": \"M0 0 ${(1..4000).joinToString(" ") { "L${random.nextInt(9999)} ${random.nextInt(9999)}" }}\" }, ")
        show { ShareChoices(large, canPublish = true) {} }
        rule.onNodeWithText("Send it").performClick()
        var sent: Intent? = null
        waitFor { shadowOf(rule.activity).nextStartedActivity?.also { sent = it } != null }
        val message = sent!!.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        val file = message.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!
        assertEquals("application/json" to "Coin.tessera.json", message.type to file.lastPathSegment)
        assertTrue(message.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        val json = rule.activity.contentResolver.openInputStream(file)!!.use { it.readBytes().decodeToString() }
        assertTrue("hidden" !in json && SharedWidget.open(json) is SharedWidget)

        rule.onNodeWithText("Publish to the community").performClick()
        waitFor { shadowOf(rule.activity).nextStartedActivity?.also { sent = it } != null }
        assertEquals("it does not fit into the form", null, sent!!.data!!.getQueryParameter("link"))
        val copied = rule.activity.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        assertEquals(json, ShareLink.unpack(copied.substringAfter('#')))
    }

    /** What GitHub would send. Null is a phone without a connection. */
    private var answers: (path: String) -> String? = { null }
    private val asked = CopyOnWriteArrayList<String>()

    private fun client() = OkHttpClient.Builder().addInterceptor { chain ->
        val path = chain.request().url.encodedPath.substringAfter("/community/")
        asked += path
        val answer = answers(path) ?: throw IOException()
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(if (answer.isEmpty()) 404 else 200).message("").body(answer.toResponseBody()).build()
    }.build()

    private fun community(onOpen: (Shared) -> Unit = {}) =
        CommunityModel(client()).also { model -> show { CommunityScreen(onBack = {}, onOpen, model) } }

    private fun entry(id: String, width: Int = 170, height: Int = 170, name: String = id.replace('-', ' ')) = """{ "id": "$id", "name": "$name", "by": "octocat", "width": $width, "height": $height, "words": [] }"""

    @Test fun `the community shows what works, finds it by words, and opens it to look at`() {
        val ids = listOf("cookie-clock", "missing-one", "fish", "broken-one", "wrong-size", "lava-lamp", "water", "cat")
        val widgets = ids.map { id -> gallery.all.find { it.id == id }?.let { entry(id, it.width, it.height, it.name) } ?: entry(id, 360) }
        val drawings = ids.associateWith(gallery::json)
        val slow = CopyOnWriteArraySet(listOf("lava-lamp"))
        answers = { path ->
            when (val id = path.removePrefix("widgets/").removeSuffix(".json")) {
                "index" -> """{ "widgets": [ ${(widgets + List(300) { entry("later-$it") }).joinToString()} ] }"""
                "missing-one" -> ""
                "broken-one" -> """{ "size": [360, 170], "draw": ["""
                else -> if (slow.remove(id)) null else drawings[id] ?: drawings["cookie-clock"]
            }
        }
        var opened: Shared? = null
        community { opened = it }
        waitForText("Fish tank clock")
        waitFor { asked.count { "lava-lamp" in it } == 2 && listOf("missing one", "broken one", "wrong size").all { rule.onAllNodesWithText(it).fetchSemanticsNodes().isEmpty() } }
        capture("community")
        assertTrue("only what is in view is loaded: ${asked.size}", asked.size < 25)
        rule.onAllNodesWithText("by octocat").onFirst().assertIsDisplayed()
        rule.onNodeWithContentDescription("Search").performClick()
        rule.onNodeWithContentDescription("Search widgets").performTextInput("lav")
        waitFor { rule.onAllNodesWithText("Fish tank clock").fetchSemanticsNodes().isEmpty() }
        val name = gallery.all.first { it.id == "lava-lamp" }.name
        rule.onNodeWithText(name).performClick()
        waitFor { opened != null }
        assertEquals("lava-lamp" to "octocat", opened!!.id to opened!!.by)
        assertEquals(name, motionOf(ShareLink.unpack(opened!!.packed)!!)!!.name)
        rule.onNodeWithContentDescription("Search widgets").performTextInput("xyz")
        waitForText("Nobody has published such a widget yet.")
    }

    @Test fun `without a connection it says so, and an empty community asks for the first widget`() {
        val model = community()
        waitForText("The widgets could not be loaded. Check your connection and try again.")
        capture("community-offline")
        answers = { """{ "widgets": [] }""" }
        rule.onNodeWithText("Try again").performClick()
        waitForText("Nothing here yet", substring = true)
        capture("community-empty")
        rule.runOnUiThread { model.load() }
        rule.waitForIdle()
        assertEquals("not again at once", 2, asked.size)
    }

    @Test fun `the ways there`() {
        waitForText("What should your widget show?")
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Community"))
        capture("home-community")
        rule.runOnUiThread { model.receive(Uri.parse("tessera://w?d=" + ShareLink.pack(price))) }
        waitForText("Keep it")
        rule.runOnUiThread { model.open(dev.tessera.app.ui.Subject(shared = Shared(ShareLink.pack(gallery.json("fish")!!), "fish-1", "octocat"))) }
        waitForText("octocat made this widget and published it", substring = true)
        capture("received-community")
        rule.onNodeWithText("Report this widget").performScrollTo().performClick()
        assertEquals("https://github.com/asliutkarsh/Tessera/issues/new?template=report.yml&widget=fish-1", shadowOf(rule.activity).nextStartedActivity.dataString)
        back()
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Restore from a file").performScrollTo()
        capture("settings-files")
        rule.onNodeWithText("Save all widgets to a file").performScrollTo().performClick()
        waitForText("Save all widgets?")
        capture("settings-save")
        rule.onNodeWithText("Cancel").performClick()
        rule.onAllNodesWithText("Save all widgets?").assertCountEquals(0)
    }

    /** Taps on something that opens Android's picker, and picks [address] there. */
    private fun pick(text: String, address: Uri): Intent {
        val activity = shadowOf(rule.activity)
        while (activity.nextStartedActivityForResult != null) Unit
        rule.onNodeWithText(text).performClick()
        rule.waitForIdle()
        val request = activity.nextStartedActivityForResult.intent
        rule.runOnUiThread { activity.receiveResult(request, Activity.RESULT_OK, Intent().setData(address)) }
        return request
    }

    @Test fun `all widgets go to a file and come back from it`() {
        waitForText("What should your widget show?")
        val id = runBlocking { graph.store.add(price) }
        rule.onNodeWithContentDescription("Settings").performClick()
        val resolver = shadowOf(rule.activity.contentResolver)
        val file = Uri.parse("content://files/backup")
        val bytes = ByteArrayOutputStream()
        resolver.registerOutputStream(file, bytes)
        rule.onNodeWithText("Save all widgets to a file").performScrollTo().performClick()
        val request = pick("Choose a place", file)
        assertTrue(Regex("tessera-backup-20[0-9-]{8}[.]zip").matches(request.getStringExtra(Intent.EXTRA_TITLE)!!))
        val saved = "Saved, with 1 widget in it. Keep the file somewhere other than on this phone."
        waitForText(saved)
        rule.onNodeWithText(saved).assertIsDisplayed()
        // Also not behind the buttons of the phone.
        assertTrue(rule.onNodeWithText(saved).getUnclippedBoundsInRoot().bottom + 20.dp < rule.onRoot().getUnclippedBoundsInRoot().bottom)

        fun restore(content: ByteArray, report: String) {
            resolver.registerInputStream(file, ByteArrayInputStream(content))
            rule.onNodeWithText("Restore from a file").performScrollTo()
            pick("Restore from a file", file)
            waitForText(report)
            rule.onNodeWithText(report).assertIsDisplayed()
        }
        restore(bytes.toByteArray(), "All of them are here already.")
        runBlocking { graph.store.delete(id) }
        restore(bytes.toByteArray(), "1 widget is back. Open it to put it on your home screen again.")
        assertEquals(id, saved().single().id)
        restore(bytes.toByteArray().copyOf(300), "This backup is damaged or not complete, so nothing was restored. Copy the file again and try once more.")
        restore(price.toByteArray(), "This file is not a backup of Tessera. The name of one begins with tessera-backup.")

        resolver.registerInputStream(file, ByteArrayInputStream(price.toByteArray()))
        rule.onNodeWithText("Open a widget from a file").performScrollTo()
        pick("Open a widget from a file", file)
        waitForText("Keep it")
    }

    @Test @Config(qualifiers = "w320dp-h640dp-night-xhdpi") fun `on a narrow phone in the dark, with large letters`() {
        fun large(content: @Composable () -> Unit) = show {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
            }
        }
        large { ShareChoices(price, canPublish = true) {} }
        capture("share-large")
        rule.onNodeWithText("Publish to the community").performScrollTo().assertIsDisplayed()
        large { Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { FilesSection({}) } }
        capture("settings-files-large")
        rule.onNodeWithText("Save all widgets to a file").performClick()
        capture("settings-save-large")
        val ids = listOf("fish", "water", "cookie-clock")
        val drawings = ids.associateWith(gallery::json)
        answers = { path ->
            val id = path.removePrefix("widgets/").removeSuffix(".json")
            if (id == "index") """{ "widgets": [ ${ids.joinToString { id -> gallery.all.first { it.id == id }.let { entry(id, it.width, it.height, it.name) } }} ] }""" else drawings[id]
        }
        val model = CommunityModel(client())
        large { CommunityScreen(onBack = {}, onOpen = {}, model) }
        waitForText("Fish tank clock")
        capture("community-large")
        val shared = Shared(ShareLink.pack(price), "coin-1", "octocat")
        large { Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) { ReceivedWidget(this@SharingTest.model, shared, price, motionOf(price)!!, AccessAsker(rule.activity) {}) } }
        capture("received-large")
    }
}
