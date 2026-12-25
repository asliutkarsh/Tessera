package dev.tessera.app

import android.app.Application
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import dev.tessera.app.data.AiAccounts
import dev.tessera.app.data.Sealer
import dev.tessera.app.data.TesseraDatabase
import dev.tessera.app.data.WidgetStore
import dev.tessera.app.ui.SetModel
import dev.tessera.app.widget.HomeWidgets
import dev.tessera.app.widget.Stages
import dev.tessera.core.FetchResult
import dev.tessera.core.ai.AiClient
import dev.tessera.core.ai.AiConnection
import dev.tessera.core.ai.AiProvider
import dev.tessera.core.ai.MotionWriter
import dev.tessera.core.ai.Part
import dev.tessera.core.ai.SetWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import okhttp3.OkHttpClient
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
import javax.crypto.spec.SecretKeySpec

/** From a style to several widgets. The AI is made up here, so nothing reaches the network. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SetTest {
    @get:Rule val phone = PhoneRule()
    private val app: Application = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(app, TesseraDatabase::class.java).build()
    private val accounts = AiAccounts(db.accounts(), Sealer { SecretKeySpec(ByteArray(32) { 1 }, "AES") }, app.getSharedPreferences("test", 0))
    private val painter = SetPainter()
    private var weather: FetchResult = FetchResult.Success("{}".encodeToByteArray())
    private val stages = Stages(app)
    private val store = WidgetStore(
        db, fetch = { weather }, readDevice = { buildJsonObject {} }, readCalendar = { _, _ -> buildJsonObject {} },
        readSteps = { null }, readMusic = { buildJsonObject {} }, readHealth = { buildJsonObject {} }, isOnline = { true },
    )
    private val models = mutableListOf<SetModel>()
    private val model by lazy { model() }

    private fun model(): SetModel {
        val ai = AiClient(OkHttpClient.Builder().addInterceptor(painter).build(), accounts::saveCredential)
        val writer = SetWriter(ai, MotionWriter(ai, { weather }, stages.ruler) { stages.locale })
        return SetModel(app, store, writer, accounts, HomeWidgets(app, store, stages), SavedStateHandle()).also { models += it }
    }

    @Before fun setMain() = Dispatchers.setMain(Dispatchers.Unconfined)

    @After fun close() {
        painter.goOn()
        models.forEach { it.stop() }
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
        throw AssertionError("Never happened: $what. The app says ${model.notice} and ${model.problems.toMap()}")
    }

    private suspend fun connect() = accounts.save(AiConnection(AiProvider.GEMINI, "not-a-real-key", "flash"))

    private suspend fun names() = store.widgets.first().map { it.name }.toSet()

    private suspend fun drawAll() {
        model.describe("Paper boats at dusk")
        model.setPlace("Pune, India")
        model.draw()
        waitUntil("all are drawn") { !model.isWorking && model.set.missing.isEmpty() }
    }

    @Test fun `a style and a place become four widgets of the user`() = runBlocking<Unit> {
        connect()
        assertEquals(listOf(Part.CLOCK, Part.WEATHER, Part.BATTERY, Part.CALENDAR), model.set.members.map { it.part })
        model.describe("Paper boats at dusk")
        assertFalse("the weather needs a place", model.isDescribed)
        drawAll()
        assertEquals(setOf("Dusk clock", "Dusk weather", "Dusk battery", "Dusk calendar"), names())
        assertEquals("as many as it says before", 5, painter.asked.size)
        assertEquals("Dusk", model.set.name)
        assertEquals("the first is what the others go by", listOf(false, false, true, true, true), painter.asked.map { "first_widget>" in it && "Dusk clock" in it })
        assertNull(model.notice)
    }

    @Test fun `what is finished stays when one fails, and that one can be tried again alone`() = runBlocking<Unit> {
        connect()
        painter.refused = "battery"
        model.describe("Paper boats at dusk")
        model.setPlace("Pune")
        model.draw()
        waitUntil("the others are done") { !model.isWorking && model.problems.isNotEmpty() }
        assertEquals(setOf(Part.BATTERY), model.problems.keys.toSet())
        assertEquals(setOf("Dusk clock", "Dusk weather", "Dusk calendar"), names())

        val restarted = model()
        assertEquals("Android may stop the app now", model.set, restarted.set)
        assertEquals(listOf(Part.BATTERY), restarted.set.missing.map { it.part })
        val before = painter.asked.size
        painter.refused = null
        restarted.retry(Part.BATTERY)
        waitUntil("it is there") { !restarted.isWorking && restarted.set.missing.isEmpty() }
        assertEquals(before + 1, painter.asked.size)
        assertEquals(4, names().size)
    }

    @Test fun `stopping in the middle keeps what is there, and the rest can follow`() = runBlocking<Unit> {
        connect()
        painter.held = "weather"
        model.describe("Paper boats at dusk")
        model.setPlace("Pune")
        model.draw()
        waitUntil("only the weather is missing") { model.set.missing.map { it.part } == listOf(Part.WEATHER) && painter.asked.size == 5 }
        assertNotNull(model.works[Part.WEATHER])
        model.stop()
        waitUntil("it has stopped") { !model.isWorking && model.works.isEmpty() }
        assertTrue("that is no mistake", model.problems.isEmpty() && model.notice == null)
        painter.goOn()
        model.draw()
        waitUntil("the rest is there") { !model.isWorking && model.set.missing.isEmpty() }
        assertEquals("nothing is paid for twice", 6, painter.asked.size)
        assertEquals(4, names().size)
    }

    @Test fun `a change gives all of them a new style, and they stay the same widgets`() = runBlocking<Unit> {
        connect()
        drawAll()
        val ids = model.set.members.map { it.id }
        painter.style = "Dawn"
        model.describeChange("Warmer colours")
        model.changeAll()
        waitUntil("all are drawn again") { !model.isWorking && model.set.edition == 2 && model.set.missing.isEmpty() }
        assertEquals(ids, model.set.members.map { it.id })
        assertEquals(setOf("Dawn clock", "Dawn weather", "Dawn battery", "Dawn calendar"), names())
        assertEquals("", model.change)
        val asked = painter.asked.drop(5)
        assertEquals(5, asked.size)
        assertTrue(asked.all { "Warmer colours" in it } && asked.drop(1).all { "current_widget" in it })
        assertTrue("each of them can be taken back", store.canUndo(ids.first()!!).first())
    }

    @Test fun `a place that is not known costs nothing`() = runBlocking<Unit> {
        connect()
        weather = FetchResult.Failure("There is no place called Punne")
        model.describe("Paper boats at dusk")
        model.setPlace("Punne")
        model.draw()
        waitUntil("it says so") { model.notice != null && !model.isWorking }
        assertEquals("There is no place called Punne", model.notice!!.text)
        assertTrue(painter.asked.isEmpty() && !model.isBegun)
    }

    @Test fun `without a key a whole set comes back in one answer, and what is missing in another`() = runBlocking<Unit> {
        model.describe("Paper boats at dusk")
        model.setPlace("Pune")
        model.draw()
        waitUntil("it asks which AI to use") { model.isChoosingAi }
        assertTrue("Paper boats at dusk" in model.prompt())
        model.paste("I cannot help with that.")
        assertTrue(model.notice!!.isError && model.isChoosingAi)

        model.paste("""Here: {"style":${painter.sheet()},"widgets":[${painter.drawing("clock")},${painter.drawing("battery")},${painter.drawing("calendar")}]}""")
        waitUntil("they are saved") { names().size == 3 && !model.isWorking }
        assertFalse(model.isChoosingAi)
        assertEquals("Dusk", model.set.name)
        assertEquals(listOf(Part.WEATHER), model.set.missing.map { it.part })
        val rest = model.prompt()
        assertTrue("only the rest is asked for", "the weather, from the source" in rest && "- 360 x 170" !in rest)
        model.paste(painter.drawing("weather"))
        waitUntil("all are there") { model.set.missing.isEmpty() && !model.isWorking }
        assertTrue(painter.asked.isEmpty())
    }

    @Test fun `a widget that the user deletes leaves the set, and the last one ends it`() = runBlocking<Unit> {
        connect()
        drawAll()
        painter.held = "weather"
        model.describeChange("Warmer colours")
        model.changeAll()
        waitUntil("only the weather is still being drawn") { model.set.missing.map { it.part } == listOf(Part.WEATHER) && model.works.size == 1 }
        store.delete(model.set.members[1].id!!)
        waitUntil("the set knows") { model.set.members.size == 3 }
        painter.goOn()
        waitUntil("it is done") { !model.isWorking }
        assertEquals("it does not come back", setOf("Dusk clock", "Dusk battery", "Dusk calendar"), names())
        assertEquals(emptyList<Any>(), model.set.missing)
        model.set.members.forEach { store.delete(it.id!!) }
        waitUntil("there is room for another") { !model.isBegun }
        assertEquals("Pune, India", model.set.place)
    }

    @Test fun `no more than six, in the same order whenever they are picked`() {
        listOf(Part.PHOTOS, Part.STEPS, Part.DATE, Part.CLOCK, Part.CLOCK).forEach(model::toggle)
        assertEquals(listOf(Part.CLOCK, Part.WEATHER, Part.BATTERY, Part.CALENDAR, Part.STEPS, Part.PHOTOS), model.set.members.map { it.part })
    }
}
