package dev.tessera.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.room.Room
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import dev.tessera.app.data.AppSettings
import dev.tessera.app.data.Sealer
import dev.tessera.app.data.TesseraDatabase
import dev.tessera.app.data.Vault
import dev.tessera.app.ui.Community
import dev.tessera.app.ui.CommunityViewModel
import dev.tessera.app.ui.settings.KeysViewModel
import dev.tessera.app.ui.share.qrCode
import dev.tessera.app.ui.textToImport
import dev.tessera.core.ImportLink
import dev.tessera.core.RestFetcher
import dev.tessera.core.Secret
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import javax.crypto.spec.SecretKeySpec

/** QR codes, links from outside, the community gallery and the page for keys. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ShareScreensTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val server = MockWebServer()
    private val directory = File(context.cacheDir, "gallery")
    private val settings = AppSettings(context.getSharedPreferences("test", 0))
    private val tea = """{ "name": "Tea", "layout": { "type": "text", "text": "Drink tea" } }"""

    @Before fun start() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        server.start()
        settings.setGalleryUrl(server.url("/index.json").toString())
    }

    @After fun stop() {
        server.close()
        Dispatchers.resetMain()
    }

    private suspend fun waitUntil(condition: () -> Boolean) = withTimeout(30_000) { while (!condition()) delay(10) }

    private fun gallery() = CommunityViewModel(settings, RestFetcher(), directory)

    private fun respond(body: String) = server.enqueue(MockResponse(body = body))

    @Test fun `a broken entry does not hide the others`() = runBlocking {
        respond("""{ "schema": 1, "widgets": [{ "author": "Ada", "template": $tea }, { "template": { "name": "Broken" } }, { "template": $tea }] }""")
        val model = gallery()
        model.open()
        waitUntil { model.state is Community.Shown }
        val items = (model.state as Community.Shown).items
        assertEquals(listOf("Tea" to "Ada", "Tea" to null), items.map { it.template.name to it.author })
        assertTrue("They open as drafts", items.all { it.id == null })
    }

    @Test fun `the last gallery opens offline, and a page that is no gallery does not replace it`() = runBlocking {
        respond("""{ "schema": 1, "widgets": [{ "template": $tea }] }""")
        gallery().run { open(); waitUntil { state is Community.Shown } }

        respond("<html>Sign in to the hotel network</html>")
        gallery().run { open(); waitUntil { state is Community.Failed } }

        server.close()
        gallery().run {
            open()
            waitUntil { (state as? Community.Shown)?.note != null }
            assertEquals("Tea", (state as Community.Shown).items.single().template.name)
        }
    }

    @Test fun `without an address nothing is loaded`() {
        settings.setGalleryUrl("")
        assertEquals(Community.NoAddress, gallery().apply { open() }.state)
        assertEquals(0, server.requestCount)
    }

    private fun decode(code: Bitmap): String {
        // Drawn with several pixels a square, as on a screen.
        val scaled = Bitmap.createScaledBitmap(code, code.width * 6, code.height * 6, false)
        val pixels = IntArray(scaled.width * scaled.height).also { scaled.getPixels(it, 0, scaled.width, 0, 0, scaled.width, scaled.height) }
        return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(scaled.width, scaled.height, pixels)))).text
    }

    @Test fun `every preset fits in a code that reads back as the same widget`() {
        context.assets.list("presets")!!.forEach { name ->
            val json = context.assets.open("presets/$name").bufferedReader().use { it.readText() }
            val code = qrCode(ImportLink.create(json))
            assertNotNull(name, code)
            assertEquals(json, textToImport(decode(code!!)))
        }
        assertNull(qrCode("x".repeat(1274)))
        assertNotNull(qrCode("x".repeat(1273)))
    }

    @Test fun `only a widget gets from the outside into the import dialog`() {
        fun view(link: String) = Intent(Intent.ACTION_VIEW, Uri.parse(link)).textToImport()
        assertEquals("https://example.com/w.json", view("tessera://import?url=https%3A%2F%2Fexample.com%2Fw.json"))
        assertEquals(tea, view(ImportLink.create(tea)))
        // This only brings the app to the front, whatever else is in it.
        assertNull(view("tessera://signed-in"))
        assertNull(view("tessera://signed-in/import?data=%7B%7D&url=https%3A%2F%2Fexample.com"))
        assertEquals(tea, textToImport(tea))
        assertNull(textToImport("WIFI:S:home;T:WPA;P:secret;;"))
        assertNull(textToImport("http://example.com/w.json"))
    }

    @Test fun `a key is saved for the bare host of whatever address was pasted`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, TesseraDatabase::class.java).build()
        val vault = Vault(db.secrets(), Sealer { SecretKeySpec(ByteArray(32) { 1 }, "AES") })
        val model = KeysViewModel(vault)
        model.name = "Weather Key"
        assertTrue(!model.isNameUsable)
        model.name = "weather_key"
        listOf("https://API.example.com/v1?x=1", "api.example.com/v1", " api.example.com ").forEach {
            model.website = it
            assertEquals("api.example.com", model.host)
        }
        listOf("", "example", "not a host").forEach {
            model.website = it
            assertNull(model.host)
        }
        model.website = "api.example.com"
        model.value = "not-a-real-key\n"
        model.save()
        waitUntil { model.value.isEmpty() }
        assertEquals(Secret("weather_key", "api.example.com", "not-a-real-key"), vault.find("weather_key"))
        db.close()
    }
}
