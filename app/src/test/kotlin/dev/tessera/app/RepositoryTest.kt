package dev.tessera.app

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import dev.tessera.app.data.AlertNotifier
import dev.tessera.app.data.ImageStore
import dev.tessera.app.data.TesseraDatabase
import dev.tessera.app.data.UnavailableException
import dev.tessera.app.data.WidgetRepository
import dev.tessera.app.ui.MainActivity
import dev.tessera.core.CounterReset
import dev.tessera.core.FormatContext
import dev.tessera.core.ParseResult
import dev.tessera.core.RenderedCard
import dev.tessera.core.RestFetcher
import dev.tessera.core.SourceFetcher
import dev.tessera.core.StepReading
import dev.tessera.core.TemplateParser
import dev.tessera.core.tracks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.IOException
import java.time.ZoneId
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class RepositoryTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, TesseraDatabase::class.java).build()
    private var now = 1_700_000_000_000L
    private var calls = 0
    private var respond: () -> Pair<Int, String> = { 200 to """{"price":10}""" }
    private var online = true
    private var steps: () -> StepReading? = { throw UnavailableException("No sensor") }
    private var calendar: () -> String = { throw UnavailableException("Allow calendar access in the app") }
    private var battery = 50
    private val fetcher = RestFetcher(
        OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            val (code, body) = respond()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("").body(body.toResponseBody()).build()
        }.build(),
    )
    private val repository = WidgetRepository(
        db, SourceFetcher(fetcher) { null }, ImageStore(context, fetcher), AlertNotifier(context),
        readDevice = { Json.parseToJsonElement("""{"battery":{"level":$battery,"charging":true},"alarm":{"next":null}}""").jsonObject },
        readCalendar = { _, _ -> Json.parseToJsonElement(calendar()).jsonObject },
        readSteps = { steps() },
        isOnline = { online },
        format = { FormatContext(Locale.US, ZoneId.of("UTC"), now) },
    )
    private val price = """{ "name": "P", "sources": { "a": { "type": "rest", "url": "https://a.example", "sample": { "price": 1 } } },
        "layout": { "type": "metric", "label": "L", "value": "{{ $.price }}" } }"""
    private val deck = """{ "name": "D", "sources": { "d": { "type": "device" } }, "layout": { "type": "deck", "rotateMinutes": 30, "cards": [
        { "type": "text", "text": "one" }, { "type": "text", "text": "two" }, { "type": "text", "text": "{{ $.battery.level }}" } ] } }"""

    @After fun close() = db.close()

    private suspend fun value(appWidgetId: Int) = (repository.observePlaced(appWidgetId).first()!!.card as RenderedCard.Metric).value

    @Test fun placedWidgetsShowRealDataOnly() = runBlocking {
        assertNull(repository.observePlaced(1).first())
        val id = repository.save(null, price)
        repository.place(1, id)
        assertEquals("Samples stay out of placed widgets", "—", value(1))
        assertTrue(repository.refresh(id))
        assertEquals("10", value(1))
    }

    @Test fun failuresKeepTheLastGoodData() = runBlocking {
        val id = repository.save(null, price)
        repository.place(1, id)
        repository.refresh(id)
        respond = { 500 to "" }
        assertFalse(repository.refresh(id))
        assertEquals("10", value(1))
        assertEquals(mapOf("a" to "HTTP 500"), repository.observePlaced(1).first()!!.errors)
        respond = { 200 to """{"price":11}""" }
        repository.refresh(id)
        assertEquals("11", value(1))
        assertTrue(repository.observePlaced(1).first()!!.errors.isEmpty())
    }

    @Test fun backgroundRunsFetchOnlyWhatIsDue() = runBlocking {
        val id = repository.save(null, price)
        repository.save(null, price.replace("a.example", "unplaced.example"))
        repository.place(1, id)
        repository.refreshPlaced()
        repository.refreshPlaced()
        assertEquals(1, calls)
        now += 30 * 60_000
        repository.refreshPlaced()
        assertEquals(2, calls)
        assertEquals("Pruning keeps what is in use", "10", value(1))
    }

    @Test fun decksTurnByHandAndOnSchedule() = runBlocking {
        val id = repository.save(null, deck)
        repository.place(1, id)
        repository.refreshPlaced()
        suspend fun page() = repository.observePlaced(1).first()!!.page
        assertEquals(0, page())
        repository.turnPage(1, -1)
        assertEquals("Wraps around", 2, page())
        assertEquals("50", (repository.observePlaced(1).first()!!.card as RenderedCard.Text).text)
        repository.turnPage(1, 1)
        repository.refreshPlaced()
        assertEquals("Not due yet", 0, page())
        now += 30 * 60_000
        repository.refreshPlaced()
        assertEquals(1, page())
    }

    @Test fun deletingATemplateEmptiesItsWidgets() = runBlocking {
        val id = repository.save(null, price)
        repository.place(1, id)
        repository.delete(id)
        assertNull(repository.observePlaced(1).first())
        assertTrue(repository.templates.first().isEmpty())
    }

    private fun metric(source: String, value: String, more: String = "") =
        """{ "name": "M", "sources": { "a": $source }, "layout": { "type": "metric", "label": "L", "value": "$value" $more } }"""

    private suspend fun place(json: String, appWidgetId: Int = 1): String = repository.save(null, json).also { repository.place(appWidgetId, it) }

    private val counter = """{ "type": "counter", "id": "water", "goal": 8 }"""

    @Test fun `quick taps on two widgets are all counted`() = runBlocking {
        place(metric(counter, "{{ ${'$'}a.value }}"))
        place(metric(counter, "{{ ${'$'}a.left }} left"), appWidgetId = 2)
        assertEquals("0", value(1))
        List(40) { async(Dispatchers.IO) { repository.count("water", CounterReset.DAILY, 0.1) } }.awaitAll()
        assertEquals("4", value(1))
        assertEquals("4 left", value(2))
        repository.count("water", CounterReset.DAILY, null)
        assertEquals("0", value(1))
    }

    @Test fun `a tap is drawn at once, without a refresh`() = runBlocking {
        place(metric(counter, "{{ ${'$'}a.value }}"))
        val values = Channel<String>(Channel.UNLIMITED)
        val collecting = launch { repository.observePlaced(1).collect { values.send((it!!.card as RenderedCard.Metric).value) } }
        assertEquals("0", values.receive())
        repository.count("water", CounterReset.DAILY, 2.0)
        assertEquals("2", values.receive())
        collecting.cancel()
    }

    @Test fun `a new day starts from zero and keeps the old count`() = runBlocking {
        place(metric(counter, "{{ ${'$'}a.value }} of {{ ${'$'}a.history }}"))
        repository.count("water", CounterReset.DAILY, 8.0)
        val days = Channel<Any?>(Channel.UNLIMITED)
        val collecting = launch { repository.observePlaced(1).collect { days.send(it!!.data.getValue("a").data.jsonObject["history"].toString()) } }
        assertEquals("[8]", days.receive())
        now += DAY
        repository.redraw()
        assertEquals("Drawn again although nothing was stored", "[8,0]", days.receive())
        collecting.cancel()
    }

    @Test fun `counts outlive the template`() = runBlocking {
        val id = place(metric(counter, "{{ ${'$'}a.value }}"))
        repository.count("water", CounterReset.DAILY, 3.0)
        repository.delete(id)
        repository.refreshPlaced()
        place(metric(counter, "{{ ${'$'}a.value }}"))
        assertEquals("3", value(1))
    }

    @Test fun `only a site that lets an online phone down has failed`() = runBlocking {
        val id = place(metric("""{ "type": "rest", "url": "https://a.example" }""", "{{ ${'$'}a.price }} {{ ${'$'}a@failed ? 'down' : 'up' }}"))
        repository.refresh(id)
        assertEquals("10 up", value(1))

        respond = { throw IOException("No route") }
        online = false
        assertFalse(repository.refresh(id))
        assertEquals("The last data stays", "10 up", value(1))
        assertEquals("The error is still there to read", 1, repository.observePlaced(1).first()!!.errors.size)
        online = true
        assertFalse(repository.refresh(id))
        assertEquals("10 down", value(1))

        online = false
        respond = { 500 to "" }
        repository.refresh(id)
        assertEquals("An answer is an answer", "10 down", value(1))
        respond = { 200 to "<html>" }
        repository.refresh(id)
        assertEquals("10 down", value(1))
        respond = { 200 to """{"price":11}""" }
        repository.refresh(id)
        assertEquals("11 up", value(1))
    }

    @Test fun `steps are counted from the first reading and survive a restart`() = runBlocking {
        place(metric("""{ "type": "steps" }""", "{{ ${'$'}a.value }}"))
        now = 1_700_000_000_000L // 22:13 in UTC
        val booted = now - 5 * DAY
        suspend fun read(sinceBoot: Long?, bootedAt: Long = booted): String {
            steps = { sinceBoot?.let { StepReading(it, bootedAt) } }
            repository.refreshPlaced()
            return value(1)
        }
        assertEquals("What came before is not known to be from today", "0", read(9_000))
        now += 15 * MINUTE
        assertEquals("250", read(9_250))
        now += 15 * MINUTE
        assertEquals("After a restart the sensor starts from zero", "290", read(40, bootedAt = now - 5 * MINUTE))
        assertEquals("No answer changes nothing", "290", read(null))
        now += 60 * MINUTE // 23:43
        assertEquals("300", read(50, bootedAt = now - 65 * MINUTE))
        now += 34 * MINUTE // 00:17
        assertEquals("Half of the time since then was yesterday", "50", read(150, bootedAt = now - 99 * MINUTE))
        steps = { throw UnavailableException("Allow physical activity access in the app") }
        repository.refreshPlaced()
        val state = repository.observePlaced(1).first()!!
        assertEquals("—", (state.card as RenderedCard.Metric).value)
        assertEquals(mapOf("a" to "Allow physical activity access in the app"), state.errors)
        assertEquals(setOf("a"), state.missing)
    }

    @Test fun `readings that overlap are not counted twice`() = runBlocking {
        val id = place(metric("""{ "type": "steps" }""", "{{ ${'$'}a.value }}"))
        var total = 100L
        steps = { StepReading(total, now - DAY).also { total += 10 } }
        List(20) { async(Dispatchers.IO) { repository.refresh(id) } }.awaitAll()
        assertEquals("190", value(1))
    }

    @Test fun `the calendar disappears with its permission`() = runBlocking {
        val id = place(metric("""{ "type": "calendar" }""", "{{ ${'$'}a.next.title }}"))
        calendar = { """{"next":{"title":"Standup"},"events":[]}""" }
        assertTrue(repository.refresh(id))
        assertEquals("Standup", value(1))
        calendar = { throw UnavailableException("Allow calendar access in the app") }
        assertTrue("Trying again soon would not help", repository.refresh(id))
        assertEquals("—", value(1))
        assertEquals(mapOf("a" to "Allow calendar access in the app"), repository.observePlaced(1).first()!!.errors)
    }

    @Test fun `the raw data of every source is passed on, without samples`() = runBlocking {
        val template = (TemplateParser.parse(
            """{ "name": "N", "sources": { "w": $counter, "d": { "type": "device" }, "r": { "type": "rest", "url": "https://a.example", "sample": { "price": 1 } } },
            "layout": { "type": "text", "text": "{{ ${'$'}r.price }} {{ ${'$'}w.value }}" } }""",
        ) as ParseResult.Valid).template
        repository.count("water", CounterReset.DAILY, 2.0)
        val before = repository.observe(template, useSamples = true).first()
        assertEquals("1 2", (before.card as RenderedCard.Text).text)
        assertEquals(setOf("w"), before.data.keys)
        assertEquals(setOf("r", "d"), before.missing)
        repository.refresh(template, force = true)
        val after = repository.observe(template, useSamples = true).first()
        assertEquals("""{"price":10}""", after.data.getValue("r").data.toString())
        assertEquals(setOf("w", "d", "r"), after.data.keys)
    }

    private val tracked = metric("""{ "type": "device" }""", "{{ ${'$'}a.battery.level }}", """, "chart": { "track": "${'$'}a.battery.level", "days": 90 }""")
    private suspend fun points(appWidgetId: Int = 1) = (repository.observePlaced(appWidgetId).first()!!.card as RenderedCard.Metric).chart?.points

    @Test fun `a tracked value gets one point for each refresh of a saved template`() = runBlocking {
        val template = (TemplateParser.parse(tracked) as ParseResult.Valid).template
        repository.refresh(template, force = true)
        now += 15 * MINUTE
        val id = place(tracked)
        listOf(50 to 15, 60 to 4, 70 to 11, 80 to 15).forEach { (level, wait) ->
            battery = level
            repository.refresh(id)
            now += wait * MINUTE
        }
        // Not the draft's, and not the 70 that came four minutes after the 60.
        assertEquals(listOf(50.0, 60.0, 80.0), points())
        now += 89 * DAY
        repository.refreshPlaced()
        assertEquals(4, points()!!.size)
        now += 2 * DAY
        repository.refreshPlaced()
        assertEquals("Older than 90 days", listOf(80.0, 80.0), points())
        assertEquals(2, db.points().observe(template.tracks.map { it.key }, since = 0).first().size)
    }

    @Test fun `values that could not be fetched again are not written down`() = runBlocking {
        val id = place(metric("""{ "type": "rest", "url": "https://a.example" }""", "x", """, "chart": { "track": "${'$'}a.price" }"""))
        repository.refresh(id)
        now += 60 * MINUTE
        respond = { 500 to "" }
        repository.refresh(id)
        assertNull("One point is not a line", points())
        respond = { 200 to """{"price":12}""" }
        repository.refresh(id)
        now += 12 * MINUTE
        repository.refreshPlaced()
        assertEquals("Nothing was due the last time", listOf(10.0, 12.0), points())
    }

    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val alerting = """{ "name": "Phone", "sources": { "a": { "type": "device" } }, "layout": { "type": "text", "text": "x" },
        "alerts": [ { "when": "${'$'}a.battery.level < 20", "message": "Only {{ ${'$'}a.battery.level }}% left", "everyMinutes": 60 } ] }"""

    private fun notified() = shadowOf(notifications).allNotifications.map {
        it.extras.getString(Notification.EXTRA_TITLE) + ": " + it.extras.getString(Notification.EXTRA_TEXT)
    }

    @Test fun `an alert notifies once when it becomes true, and replaces itself`() = runBlocking {
        place(alerting)
        repository.refreshPlaced()
        assertEquals(emptyList<String>(), notified())
        battery = 15
        repository.refreshPlaced()
        assertEquals(listOf("Phone: Only 15% left"), notified())
        val notification = shadowOf(notifications).allNotifications.single()
        assertEquals(MainActivity::class.java.name, shadowOf(notification.contentIntent).savedIntent.component!!.className)
        assertEquals("Widget alerts", notifications.getNotificationChannel(notification.channelId).name)

        notifications.cancelAll()
        battery = 14
        repository.refreshPlaced()
        assertEquals("Still true is not news", emptyList<String>(), notified())
        battery = 90
        repository.refreshPlaced()
        now += 61 * MINUTE
        battery = 10
        repository.refreshPlaced()
        battery = 90
        repository.refreshPlaced()
        now += 61 * MINUTE
        battery = 9
        repository.refreshPlaced()
        assertEquals(listOf("Phone: Only 9% left"), notified())
    }

    @Test fun `an alert on a counter does not wait for a refresh`() = runBlocking {
        val goal = metric(counter, "x").replace("\"layout\"", """"alerts": [ { "when": "${'$'}a.left == 0", "message": "Done" } ], "layout"""")
        place(goal)
        repository.count("water", CounterReset.DAILY, 7.0)
        assertEquals(emptyList<String>(), notified())
        repository.count("water", CounterReset.DAILY, 1.0)
        assertEquals(listOf("M: Done"), notified())
    }

    @Test fun `alerts are silent for drafts, for templates that are not placed, and without permission`() = runBlocking {
        battery = 5
        repository.refresh((TemplateParser.parse(alerting) as ParseResult.Valid).template, force = true)
        val id = repository.save(null, alerting)
        repository.refresh(id)
        repository.observe((TemplateParser.parse(alerting) as ParseResult.Valid).template).first()
        assertEquals(emptyList<String>(), notified())

        repository.place(1, id)
        shadowOf(notifications).setNotificationsEnabled(false)
        repository.refresh(id)
        assertEquals(emptyList<String>(), notified())
        shadowOf(notifications).setNotificationsEnabled(true)
        repository.refresh(id)
        assertEquals("Allowed later, it is still news", listOf("Phone: Only 5% left"), notified())
    }

    @Test fun `pruning keeps the alerts and points of saved templates only`() = runBlocking {
        battery = 5
        val alert = place(alerting)
        val chart = place(tracked, appWidgetId = 2)
        repository.refreshPlaced()
        suspend fun rows(table: String) = withContext(Dispatchers.IO) { db.query("SELECT * FROM $table", null).use { it.count } }
        assertEquals(listOf(1, 1, 1), listOf(rows("alerts"), rows("points"), rows("responses")))
        repository.removePlacement(1)
        repository.refreshPlaced()
        assertEquals("Saved is enough", 1, rows("alerts"))
        repository.delete(alert)
        repository.delete(chart)
        repository.refreshPlaced()
        assertEquals("A widget that is still being made may need it", listOf(0, 0, 1), listOf(rows("alerts"), rows("points"), rows("responses")))
        now += DAY + MINUTE
        repository.refreshPlaced()
        assertEquals(listOf(0, 0, 0), listOf(rows("alerts"), rows("points"), rows("responses")))
    }

    private companion object {
        const val MINUTE = 60_000L
        const val DAY = 24 * 60 * MINUTE
    }
}
