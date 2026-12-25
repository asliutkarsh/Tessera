package dev.tessera.app

import android.content.Context
import androidx.room.Room
import dev.tessera.app.data.TesseraDatabase
import dev.tessera.app.data.UnavailableException
import dev.tessera.app.data.WidgetStore
import dev.tessera.app.data.motionOf
import dev.tessera.core.FetchResult
import dev.tessera.core.HealthSource
import dev.tessera.core.Own
import dev.tessera.core.StepReading
import dev.tessera.core.motion.Tap
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class StoreTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, TesseraDatabase::class.java).build()
    private var now = ZonedDateTime.parse("2026-06-10T12:00:00Z[UTC]")
    private var calls = 0
    private var respond: () -> FetchResult = { FetchResult.Success("""{"price":10}""".toByteArray()) }
    private var online = true
    private var steps: () -> StepReading? = { throw UnavailableException("No sensor") }
    private var health: (HealthSource) -> JsonObject? = { throw UnavailableException("Allow it in the app") }
    private val store = WidgetStore(
        db, fetch = { calls++; respond() },
        readDevice = { Json.parseToJsonElement("""{"battery":{"level":50}}""").jsonObject },
        readCalendar = { _, _ -> throw UnavailableException("Allow calendar access in the app") },
        readSteps = { steps() }, readMusic = { throw UnavailableException("Get the add-on") }, readHealth = { health(it) }, isOnline = { online }, now = { now },
    )

    private fun json(data: String, name: String = "W") = """{ "name": "$name", "size": [170, 170], "data": { "a": $data }, "draw": [{ "type": "circle", "r": 5, "fill": "#ffffff" }] }"""
    private val price = json("""{ "type": "rest", "url": "https://a.example/price", "sample": { "price": 1 }, "refreshMinutes": 60 }""")
    private val water = json("""{ "type": "counter", "goal": 8 }""")
    private val walk = json("""{ "type": "steps", "goal": 8000 }""")

    @After fun close() = db.close()

    private suspend fun data(json: String, id: String? = null, samples: Boolean = false) = store.contents(id, motionOf(json)!!, samples).first()
    private suspend fun value(json: String, field: String, id: String? = null, samples: Boolean = false) =
        data(json, id, samples).data["a"]?.jsonObject?.get(field)?.jsonPrimitive?.content

    private suspend fun refresh(json: String, force: Boolean = true) = store.refresh(motionOf(json)!!.sources.values, force)

    @Test fun `examples stay out of widgets on the home screen`() = runBlocking {
        assertNull(value(price, "price"))
        assertEquals("1", value(price, "price", samples = true))
        assertTrue(refresh(price))
        assertEquals("10", value(price, "price"))
    }

    @Test fun `a failure keeps the last good data and says what is wrong`() = runBlocking {
        refresh(price)
        respond = { FetchResult.Failure("HTTP 500") }
        assertFalse(refresh(price))
        assertEquals("10", value(price, "price"))
        assertEquals(mapOf("a" to "HTTP 500"), data(price).errors)
        respond = { FetchResult.Success("""{"price":11}""".toByteArray()) }
        refresh(price)
        assertEquals("11", value(price, "price"))
        assertTrue(data(price).errors.isEmpty())
    }

    @Test fun `only what is on the home screen and due is read in the background, once for all`() = runBlocking {
        store.place(1, store.add(price))
        store.place(2, store.add(price.replace("\"W\"", "\"V\"")))
        store.add(json("""{ "type": "rest", "url": "https://unplaced.example" }"""))
        assertTrue(store.refreshPlaced())
        assertEquals(1, calls)
        now = now.plusMinutes(30)
        store.refreshPlaced()
        assertEquals("Not due yet", 1, calls)
        now = now.plusMinutes(31)
        store.refreshPlaced()
        assertEquals(2, calls)
    }

    @Test fun `quick taps all count, each widget has its own counters, and a new day starts at zero`() = runBlocking {
        val (mine, other) = store.add(water) to store.add(water)
        val before = List(20) { async(Dispatchers.Default) { store.act(mine, listOf(Tap.Add("a", 1.0)))["a"] } }.awaitAll()
        assertEquals((0 until 20).map { it.toDouble() }, before.map { it!! }.sorted())
        assertEquals("20", value(water, "value", mine))
        assertEquals("A new widget starts empty, whatever the example shows", "0", value(water, "value", other, samples = true))
        assertTrue(value(water, "value", samples = true)!!.toDouble() > 0)
        assertNull("There is no such counter", store.act(mine, listOf(Tap.Add("b", 1.0)))["b"])
        now = now.plusDays(1)
        assertEquals("0", value(water, "value", mine))
        assertEquals("1", value(water, "streak", mine))
        store.act(mine, listOf(Tap.Add("a", 3.0)))["a"]
        store.act(mine, listOf(Tap.Reset("a")))["a"]
        assertEquals("0", value(water, "value", mine))
    }

    @Test fun `changes can be taken back one by one, and what was counted stays`() = runBlocking {
        val id = store.add(water)
        store.act(id, listOf(Tap.Add("a", 2.0)))["a"]
        store.change(id, json("""{ "type": "counter", "goal": 4 }""", "Second"))
        store.change(id, json("""{ "type": "counter", "goal": 2 }""", "Third"))
        assertEquals("Third", store.get(id)!!.name)
        store.undo(id)
        assertEquals("Second", store.get(id)!!.name)
        store.undo(id)
        assertEquals("W", store.get(id)!!.name)
        assertFalse(store.canUndo(id).first())
        store.undo(id)
        assertEquals("W", store.get(id)!!.name)
        assertEquals("2", value(water, "value", id))
    }

    @Test fun `one tap can do several things, and nothing that the widget does not have`() = runBlocking {
        val many = json("""{ "type": "counter", "resets": "never" }, "l": { "type": "list" }, "f": { "type": "timer", "minutes": 25 }""")
        val id = store.add(many)
        assertEquals(mapOf("a" to 0.0), store.act(id, listOf(Tap.Set("a", 3.0), Tap.Add("a", 2.0), Tap.Tick("a", 0), Tap.Timer("l", Own.TimerChange.START), Tap.Tick("l", 0))))
        assertEquals("5", value(many, "value", id))
        repeat(30) { assertTrue(store.act(id, listOf(Tap.Roll("a", 3))).getValue("a") in 1.0..5.0) }
        assertEquals(mapOf("f" to 0.0), store.act(id, listOf(Tap.Timer("f", Own.TimerChange.START))))
        assertEquals(mapOf("f" to now.plusMinutes(25).toInstant().toEpochMilli()), store.timerEnds(id))
        store.act(id, listOf(Tap.Timer("f", Own.TimerChange.STOP)))
        assertEquals(mapOf("f" to null), store.timerEnds(id))
    }

    @Test fun `what was filled in is shown instead of the example, and lines can be ticked off`() = runBlocking {
        val list = json("""{ "type": "list", "sample": ["One", "Two", "Three"] }""")
        val id = store.add(list)
        assertNull(value(list, "count", id))
        assertEquals("3", value(list, "count", id, samples = true))
        store.setAnswer(id, "a", Own.write(listOf(Own.Line("Milk"), Own.Line("Bread"))))
        assertEquals("2", value(list, "count", id, samples = true))
        assertEquals(mapOf("a" to 0.0), store.act(id, listOf(Tap.Tick("a", 1))))
        assertEquals("1", value(list, "done", id))
        assertEquals(setOf("a"), store.observeAnswers(id).first().keys)
        store.delete(id)
        assertEquals(emptyList<Any>(), store.answers())
    }

    @Test fun `a stack brings along what its widgets have counted, and counts for itself from then on`() = runBlocking {
        val first = store.add(water)
        store.act(first, listOf(Tap.Add("a", 3.0)))
        val stack = store.stack(listOf(first to water, null to json("""{ "type": "text" }""", "Note")))
        val json = store.get(stack)!!.json
        store.act(stack, listOf(Tap.Add("0/a", 1.0), Tap.Add("card", 1.0)))
        store.setAnswer(stack, "1/a", JsonPrimitive("Hello"))
        suspend fun value(name: String) = data(json, stack).data[name]?.jsonObject?.get("value")?.jsonPrimitive?.content
        assertEquals(listOf("4", "Hello", "1"), listOf("0/a", "1/a", "card").map { value(it) })
        assertEquals("3", value(water, "value", first))
    }

    @Test fun `deleting takes everything with it, and leaves other widgets alone`() = runBlocking {
        val (gone, kept) = store.add(water) to store.add(water)
        listOf(gone, kept).forEachIndexed { i, id ->
            store.change(id, water)
            store.act(id, listOf(Tap.Add("a", 1.0)))["a"]
            store.place(i + 1, id)
        }
        store.delete(gone)
        assertNull(store.placed(1))
        assertEquals(listOf(2), store.places())
        assertEquals(kept, store.placed(2)!!.id)
        assertEquals("1", value(water, "value", kept))
        assertNull(db.counts().get("$gone/a", "2026-06-10"))
        assertFalse(store.canUndo(gone).first())
    }

    @Test fun `steps are counted from the first reading on, for all widgets together`() = runBlocking {
        val booted = now.minusDays(2).toInstant().toEpochMilli()
        refresh(walk)
        assertEquals(mapOf("a" to "No sensor"), data(walk).errors)
        steps = { StepReading(1000, booted) }
        refresh(walk)
        assertEquals("0", value(walk, "value"))
        steps = { StepReading(1500, booted) }
        now = now.plusHours(1)
        refresh(walk)
        assertEquals("500", value(walk, "value"))
        assertEquals("7500", value(walk, "left"))
        steps = { StepReading(40, now.toInstant().toEpochMilli()) }
        now = now.plusMinutes(5)
        refresh(walk)
        assertEquals("After a restart the sensor starts again", "540", value(walk, "value"))
    }

    @Test fun `widgets with different goals share what was read about a night`() = runBlocking {
        var reads = 0
        health = { reads++; Json.parseToJsonElement("""{ "value": 7.5 }""").jsonObject }
        val seven = json("""{ "type": "sleep", "goal": 7 }""")
        val nine = json("""{ "type": "sleep", "goal": 9 }""")
        store.refresh(motionOf(seven)!!.sources.values, force = false)
        assertEquals(listOf("7.5", "7.0", "7.5", "9.0"), listOf(value(seven, "value"), value(seven, "goal"), value(nine, "value"), value(nine, "goal")))
        assertEquals(1, reads)
    }

    @Test fun `Health Connect is asked every 15 minutes, and what it said stays while it does not answer`() = runBlocking {
        var reads = 0
        var night: String? = """{ "value": 7.5 }"""
        health = { reads++; night?.let { Json.parseToJsonElement(it).jsonObject } }
        val sleep = json("""{ "type": "sleep" }""")
        refresh(sleep, force = false)
        now = now.plusMinutes(5)
        refresh(sleep, force = false)
        assertEquals("not due yet", 1, reads)
        refresh(sleep, force = true)
        assertEquals("but whoever asks gets an answer", 2, reads)
        night = null
        now = now.plusHours(1)
        refresh(sleep, force = false)
        assertEquals("7.5", value(sleep, "value"))
        health = { throw UnavailableException("Allow it in the app") }
        refresh(sleep, force = false)
        assertNull("gone when it is no longer allowed", value(sleep, "value"))
        health = { null }
        refresh(sleep, force = false)
        assertEquals("Health Connect did not answer. Open Tessera and try again", store.contents(null, motionOf(sleep)!!).first().errors["a"])
    }
}
