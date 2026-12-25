package dev.tessera.app

import android.app.Application
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import dev.tessera.app.data.AiAccounts
import dev.tessera.app.data.Sealer
import dev.tessera.app.data.TesseraDatabase
import dev.tessera.app.data.WidgetStore
import dev.tessera.app.data.motionOf
import dev.tessera.app.ui.MakerModel
import dev.tessera.app.ui.Subject
import dev.tessera.app.ui.WidgetSize
import dev.tessera.app.widget.HomeWidgets
import dev.tessera.app.widget.Stages
import dev.tessera.core.WeatherSource
import dev.tessera.core.ai.AiClient
import dev.tessera.core.ai.AiConnection
import dev.tessera.core.ai.AiProvider
import dev.tessera.core.ai.MotionWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.Pipe
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.spec.SecretKeySpec

/** From a description to a widget. The AI is made up here, so nothing reaches the network. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MakerTest {
    @get:Rule val phone = PhoneRule()
    private val app: Application = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(app, TesseraDatabase::class.java).build()
    private val accounts = AiAccounts(db.accounts(), Sealer { SecretKeySpec(ByteArray(32) { 1 }, "AES") }, app.getSharedPreferences("test", 0))
    private val requests = CopyOnWriteArrayList<Request>()
    private var status = 200

    /** What the AI has said so far. Closing it ends the answer. */
    private var answer = Pipe(1_000_000)
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val response = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status).message("")
            .body(answer.source.buffer().asResponseBody("text/event-stream".toMediaType())).build()
        // Only now, because the tests change the answer for the next request as soon as there is one.
        requests += chain.request()
        response
    }.build()
    private val stages = Stages(app)
    private val store = WidgetStore(
        db, fetch = { error("Nothing here needs the network") }, readDevice = { buildJsonObject {} }, readCalendar = { _, _ -> buildJsonObject {} },
        readSteps = { null }, readMusic = { buildJsonObject {} }, readHealth = { buildJsonObject {} }, isOnline = { true },
    )
    private val state = SavedStateHandle()
    private val models = mutableListOf<MakerModel>()
    private val model by lazy { model(state) }

    private fun model(state: SavedStateHandle) = MakerModel(
        app, store, MotionWriter(AiClient(http, accounts::saveCredential), { error("No network") }, stages.ruler) { stages.locale },
        accounts, HomeWidgets(app, store, stages), state,
    ).also(models::add)

    private val tea = """{ "name": "Tea", "size": [170, 170], "background": "#224466",
        "draw": [{ "type": "circle", "cx": 85, "cy": 85, "r": 40, "fill": "#FFCC00" }, { "type": "text", "x": 20, "y": 150, "text": "Tea", "size": 20 }] }"""

    @Before fun setMain() = Dispatchers.setMain(Dispatchers.Unconfined)

    @After fun close() {
        model.stop()
        // Android does this when a screen is closed. What still runs would look into a closed database, and the next test fails for it.
        models.forEach { it.viewModelScope.cancel() }
        db.close()
        Dispatchers.resetMain()
    }

    private suspend fun waitUntil(what: String, condition: suspend () -> Boolean) = try {
        withTimeout(20_000) {
            while (!condition()) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(10)
            }
        }
    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
        throw AssertionError("Never happened: $what. The app says ${model.notice}")
    }

    private fun say(text: String) = answer.sink.buffer().run {
        writeUtf8("""data: {"candidates":[{"content":{"parts":[{"text":${JsonPrimitive(text)}}]}}]}""" + "\n\n").flush()
    }

    private fun finish() {
        answer.sink.buffer().run { writeUtf8("""data: {"candidates":[{"content":{"parts":[{"text":""}]},"finishReason":"STOP"}]}""" + "\n\n").flush() }
        answer.sink.close()
    }

    private suspend fun connect() = accounts.save(AiConnection(AiProvider.GEMINI, "not-a-real-key", "flash"))

    private fun Request.text() = Buffer().also { body?.writeTo(it) }.readUtf8()

    private suspend fun drawTea() {
        answer = Pipe(1_000_000)
        say(tea)
        finish()
        val asked = requests.size
        model.draw()
        // Nobody wants to pay twice for an impatient finger.
        model.draw()
        waitUntil("the drawing is done") { requests.size > asked && model.work == null && model.step == null }
        assertEquals(asked + 1, requests.size)
    }

    @Test fun `a widget appears piece by piece, and is one of the user's when it is done`() = runBlocking<Unit> {
        connect()
        model.pick(WidgetSize.SMALL)
        model.describe("A cup of tea")
        model.draw()
        waitUntil("the AI is asked") { requests.isNotEmpty() }
        assertTrue("A cup of tea" in requests[0].text() && "170 x 170" in requests[0].text())
        assertTrue(model.subject!!.isNew && model.isWorkingHere)
        assertNull("There is nothing to see yet", model.draft.value)

        say(tea.substringBefore(", { \"type\": \"text\""))
        waitUntil("there is a first shape") { model.draft.value != null }
        assertEquals(MotionWriter.Step.DRAWING, model.step)
        assertNotNull("What is there can be drawn", motionOf(model.draft.value!!))
        assertEquals("Nothing is kept yet", emptyList<Any>(), store.widgets.first())

        say(", { \"type\": \"text\"" + tea.substringAfter(", { \"type\": \"text\""))
        finish()
        waitUntil("it is done") { model.work == null }
        val saved = store.widgets.first().single()
        assertEquals("Tea", saved.name)
        assertEquals(Subject(id = saved.id), model.subject)
        assertEquals("The next one starts with an empty field", "", model.request)
        assertNull(model.notice)
        assertNull(model.draft.value)
    }

    @Test fun `a change replaces the drawing, and can be taken back`() = runBlocking<Unit> {
        connect()
        val id = store.add(tea)
        model.open(Subject(id = id))
        launch { model.drawing.collect {} }.also { collector ->
            waitUntil("it is open") { model.drawing.value != null }
            model.describeChange("Call it Chai")
            answer = Pipe(1_000_000)
            say(tea.replace("Tea", "Chai"))
            finish()
            model.draw()
            waitUntil("the change is there") { model.drawing.value?.contains("Chai") == true && model.work == null }
            assertTrue("The AI sees what to change", "current_widget" in requests[0].text() && "Call it Chai" in requests[0].text())
            assertEquals("Chai", store.get(id)!!.name)
            assertEquals("", model.change)
            assertTrue(store.canUndo(id).first())
            model.undo()
            waitUntil("it is Tea again") { store.get(id)!!.name == "Tea" }
            assertFalse(store.canUndo(id).first())
            collector.cancel()
        }
    }

    @Test fun `changing a ready-made widget makes a new one`() = runBlocking<Unit> {
        connect()
        launch { model.drawing.collect {} }.also { collector ->
            model.open(Subject(readyMade = "water"))
            model.describeChange("Tea instead of water")
            drawTea()
            assertEquals("Tea", store.widgets.first().single().name)
            assertEquals(store.widgets.first().single().id, model.subject!!.id)
            assertTrue(model.gallery.json("water")!!.contains("\"Water\""))
            collector.cancel()
        }
    }

    @Test fun `it goes on being drawn while something else is open`() = runBlocking<Unit> {
        connect()
        model.describe("A cup of tea")
        model.draw()
        waitUntil("the AI is asked") { requests.isNotEmpty() }
        model.open(null)
        assertNotNull(model.work)
        say(tea)
        finish()
        waitUntil("it is done") { model.work == null }
        assertNull("Nothing opens by itself", model.subject)
        assertEquals("Tea", store.widgets.first().single().name)
    }

    @Test fun `the next idea may be typed while one is being drawn`() = runBlocking<Unit> {
        connect()
        model.describe("A cup of tea")
        model.draw()
        waitUntil("it asks") { requests.isNotEmpty() }
        model.open(null)
        model.describe("A bowl of soup")
        say(tea)
        finish()
        waitUntil("the widget is there") { model.work == null && store.widgets.first().isNotEmpty() }
        assertEquals("A bowl of soup", model.request)
    }

    @Test fun `stopping keeps the description, and so does a refusal`() = runBlocking<Unit> {
        connect()
        model.describe("A cup of tea")
        model.draw()
        waitUntil("the AI is asked") { requests.isNotEmpty() }
        model.stop()
        waitUntil("it has stopped") { model.work == null && model.step == null }
        assertNull(model.subject)
        assertNull(model.notice)
        assertEquals("A cup of tea", model.request)

        status = 401
        answer = Pipe(1_000_000)
        answer.sink.buffer().use { it.writeUtf8("""{ "error": { "message": "API key not valid", "status": "UNAUTHENTICATED" } }""") }
        model.draw()
        waitUntil("there is a message") { model.notice != null && model.work == null }
        assertTrue(model.notice!!.isError)
        assertEquals(AiClient.keyPage(AiProvider.GEMINI), model.notice!!.link)
        assertEquals("A cup of tea", model.request)
        assertEquals(emptyList<Any>(), store.widgets.first())

        status = 200
        drawTea()
        assertEquals("Trying again from there works", "Tea", store.widgets.first().single().name)
    }

    @Test fun `without an AI the request goes to any other app, and the answer comes back`() = runBlocking<Unit> {
        model.describe("A cup of tea")
        model.draw()
        waitUntil("it asks which AI to use") { model.isChoosingAi }
        assertNull(model.subject)
        val prompt = model.prompt()
        assertTrue("A cup of tea" in prompt && "\"draw\"" in prompt)

        model.paste("I cannot help with that.")
        assertTrue(model.notice!!.isError && model.isChoosingAi)
        model.paste("Here you go:\n```json\n$tea\n```\nEnjoy.")
        waitUntil("it is saved") { store.widgets.first().size == 1 }
        assertNull(model.notice)
        assertFalse(model.isChoosingAi)
        assertEquals(store.widgets.first().single().id, model.subject!!.id)
        assertTrue(requests.isEmpty())
    }

    private val pictures get() = File(app.cacheDir, "pictures").walk().filter { it.isFile }.toList()

    /** The picture in a request, as the AI gets it. */
    private fun Request.picture() = Base64.getDecoder().decode(text().substringAfter("\"mimeType\":\"image/jpeg\",\"data\":\"").substringBefore('"'))

    @Test fun `a picture goes to the AI without the place where it was taken, and is gone afterwards`() = runBlocking<Unit> {
        connect()
        assertFalse(model.hasRequest)
        model.receivePicture(OtherApp.photo())
        waitUntil("the picture is there") { model.picture != null }
        assertTrue("a picture says enough", model.hasRequest)
        assertEquals("it is still there when Android has stopped the app", model.picture, model(state).picture)

        drawTea()
        val sent = File(app.cacheDir, "sent.jpg").apply { writeBytes(requests.single().picture()) }
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true; BitmapFactory.decodeFile(sent.path, this) }
        assertEquals(1536 to 1024, size.outWidth to size.outHeight)
        assertNull(ExifInterface(sent.path).getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertTrue("Make a widget that looks like this picture." in requests.single().text())
        assertNull(model.picture)
        assertEquals(emptyList<File>(), pictures)
    }

    @Test fun `a picture stays while it is needed, and belongs to what it was added to`() = runBlocking<Unit> {
        connect()
        val photo = OtherApp.photo(300, 200)
        model.addPicture(photo)
        waitUntil("the picture is there") { model.picture != null }
        status = 500
        answer.sink.close()
        model.draw()
        waitUntil("there is a message") { model.notice != null && model.work == null }
        assertNotNull("for trying again", model.picture)

        model.open(Subject(readyMade = "water"))
        assertNull("this one has none", model.picture)
        model.addPicture(photo)
        waitUntil("the other picture is there") { model.picture != null }
        assertEquals(2, pictures.size)
        model.open(null)
        assertEquals("only the change is given up", listOf(model.picture), pictures)

        model.removePicture()
        assertTrue(pictures.isEmpty() && !model.hasRequest)
        model.receivePicture(Uri.parse("content://other.app/nothing"))
        waitUntil("it says so") { model.notice?.isError == true }
        model.receivePicture(Uri.fromFile(app.getDatabasePath("tessera.db")))
        assertNull(model.picture)
    }

    @Test fun `what was typed and open survives a restart of the app`() = runBlocking<Unit> {
        val id = store.add(tea)
        model.describe("Something new")
        model.pick(WidgetSize.LARGE)
        model.open(Subject(id = id))
        model.describeChange("Greener")
        model(state).run {
            assertEquals("Something new", request)
            assertEquals(WidgetSize.LARGE, size)
            assertEquals(Subject(id = id), subject)
            assertEquals("Greener", change)
        }
    }

    @Test fun `the weather of another place, also in the words on it`() = runBlocking<Unit> {
        launch { model.drawing.collect {} }.also { collector ->
            val other = """{ "name": "Harbour", "size": [170, 170], "data": { "s": { "type": "steps" } }, "draw": [{ "type": "text", "text": "Mumbai", "size": 20 }] }"""
            assertEquals("Only where there is weather", motionOf(other)!!.root.toString(), dev.tessera.app.data.withPlace(other, "Pune"))
            val moved = dev.tessera.app.data.withPlace(model.gallery.json("mumbai")!!, "Pune, India")
            assertEquals("Pune, India", motionOf(moved)!!.sources.values.filterIsInstance<WeatherSource>().single().place)
            assertFalse("\"Mumbai\"" in moved)
            collector.cancel()
        }
    }
}
