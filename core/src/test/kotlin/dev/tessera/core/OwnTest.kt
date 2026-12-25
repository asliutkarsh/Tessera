package dev.tessera.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZonedDateTime

class OwnTest {
    private val now = ZonedDateTime.parse("2026-12-24T10:08:20+01:00[Europe/Berlin]")
    private val millis = now.toInstant().toEpochMilli()
    private fun JsonObject?.part(name: String) = this!!.getValue(name).toString()

    @Test fun `nothing is there until it was filled in`() {
        listOf(TextSource(), ListSource(), DateSource(), PhotosSource(), AppsSource(), ContactsSource()).forEach { source ->
            listOf(null, JsonNull, JsonPrimitive("  "), JsonArray(emptyList()), JsonPrimitive(3).takeIf { source !is TextSource }).forEach { assertNull("$source $it", Own.data(source, it, now)) }
            assertNotNull("$source", Own.data(source, Own.sample(source, now.toLocalDate()), now))
        }
    }

    @Test fun `lines can be ticked off and back on`() {
        val stored = Own.write(listOf(Own.Line(" Milk "), Own.Line(""), Own.Line("Bread", true)))
        assertEquals(listOf(Own.Line("Milk"), Own.Line("Bread", true)), Own.lines(stored))
        val ticked = Own.tick(Own.tick(stored, 0), 1)
        assertEquals(listOf(true, false), Own.lines(ticked).map { it.done })
        assertEquals(ticked, Own.tick(ticked, 9))
        Own.data(ListSource(), ticked, now).let { assertEquals("2 1 1", "${it.part("count")} ${it.part("done")} ${it.part("left")}") }
    }

    private fun day(date: String, today: String = "2026-12-24") = Own.data(DateSource(), JsonPrimitive(date), ZonedDateTime.parse("${today}T23:30:00+01:00[Europe/Berlin]"))

    @Test fun `a day says how far away it is and when it comes round again`() {
        day("2027-01-14").let { assertEquals("21 \"2027-01-14\" 21 0", "${it.part("days")} ${it.part("next")} ${it.part("nextDays")} ${it.part("years")}") }
        day("1990-12-24").let { assertEquals("\"2026-12-24\" 0 36", "${it.part("next")} ${it.part("nextDays")} ${it.part("years")}") }
        day("1990-12-23").let { assertEquals("\"2027-12-23\" 364 36", "${it.part("next")} ${it.part("nextDays")} ${it.part("years")}") }
        assertEquals("\"2027-02-28\"", day("2024-02-29").part("next"))
        assertEquals("\"2028-02-29\"", day("2024-02-29", "2028-01-05").part("next"))
        assertNull(day("soon"))
        assertNull(day("0001-01-01"))
    }

    @Test fun `people and apps`() {
        assertEquals(listOf("MR", "M", "AC", "?", "ÉZ"), listOf("Maya Rao", "Mum", "Ana (work) B. Costa", "  ", "Élodie Zola").map(Own::initials))
        val apps = JsonArray(List(20) { buildJsonObject { put("name", "App $it"); put("app", "a.b/$it") } })
        val data = Own.data(AppsSource(count = 3), apps, now)!!
        assertEquals("3", data.part("count"))
        assertEquals("""{"name":"App 0","icon":"icon:a.b/0","glyph":"glyph:a.b/0"}""", (data["items"] as JsonArray)[0].toString())
        assertEquals("12", Own.data(AppsSource(count = 99), apps, now).part("count"))
    }

    private val focus = TimerSource(25.0)
    private fun JsonElement?.at(minutes: Double, source: TimerSource = focus) = Own.data(source, this, now.plusSeconds((minutes * 60).toLong()))!!
    private fun JsonElement?.then(change: Own.TimerChange, minutes: Double, source: TimerSource = focus) = Own.change(source, this, change, millis + (minutes * 60_000).toLong())

    @Test fun `a timer runs, waits and starts again`() {
        assertEquals("false 1500.0 0", (null as JsonElement?).at(0.0).let { "${it.part("running")} ${it.part("left")} ${it.part("rounds")}" })
        val started = null.then(Own.TimerChange.TOGGLE, 0.0)
        assertEquals(millis + 25 * 60_000, Own.end(focus, started))
        assertEquals("1200.0 300.0 true", started.at(5.0).let { "${it.part("left")} ${it.part("passed")} ${it.part("running")}" })
        val waiting = started.then(Own.TimerChange.TOGGLE, 10.0)
        assertNull(Own.end(focus, waiting))
        assertEquals("900.0 false", waiting.at(60.0).let { "${it.part("left")} ${it.part("running")}" })
        val again = waiting.then(Own.TimerChange.START, 60.0)
        assertEquals("600.0", again.at(65.0).part("left"))
        assertEquals("the start is where a clock would have begun", "${millis + 50 * 60_000}", again.at(65.0).part("start"))
        assertEquals("nothing changes when it is started twice", again, again.then(Own.TimerChange.START, 66.0))
        assertEquals("0.0 false true 1", again.at(75.0).let { "${it.part("left")} ${it.part("running")} ${it.part("done")} ${it.part("rounds")}" })
        val next = again.then(Own.TimerChange.TOGGLE, 80.0)
        assertEquals("1500.0 true 1", next.at(80.0).let { "${it.part("left")} ${it.part("running")} ${it.part("rounds")}" })
        assertEquals("1500.0 false 0", next.then(Own.TimerChange.RESET, 90.0).at(90.0).let { "${it.part("left")} ${it.part("running")} ${it.part("rounds")}" })
    }

    @Test fun `one without minutes counts up for ever`() {
        val up = TimerSource()
        val started = null.then(Own.TimerChange.START, 0.0, up)
        assertNull(Own.end(up, started))
        assertEquals("9000.0 true false", started.at(150.0, up).let { "${it.part("passed")} ${it.part("running")} ${it.part("done")}" })
    }

    @Test fun `examples are complete`() {
        assertEquals(LocalDate.parse("2027-02-09").toString(), (Own.sample(DateSource(), now.toLocalDate()) as JsonPrimitive).content)
        assertEquals(5, (Own.sample(PhotosSource(count = 5), now.toLocalDate()) as JsonArray).size)
    }
}
