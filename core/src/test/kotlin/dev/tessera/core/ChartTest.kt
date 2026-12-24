package dev.tessera.core

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

class ChartTest {
    private val now = 1_700_000_000_000L
    private val day = 24 * 60 * 60_000L
    private val format = FormatContext(Locale.US, ZoneId.of("UTC"), now)

    private fun template(chart: Chart, label: String = "Gold", url: String = "https://example.com", more: Map<String, Source> = emptyMap()) =
        WidgetTemplate(
            name = "T",
            sources = mapOf("gold" to RestSource(url)) + more,
            layout = MetricCard(label = label, value = "1", chart = chart),
        )

    private fun data(json: String) = mapOf("gold" to SourceSnapshot(Json.parseToJsonElement(json), now))

    private fun points(
        chart: Chart,
        json: String = "{}",
        useSamples: Boolean = false,
        history: Map<String, List<Sample>> = emptyMap(),
    ) = (Renderer.render(template(chart), data(json), format, useSamples, history = history).cards.single() as RenderedCard.Metric).chart?.points

    @Test fun `values come from an array or from many places, and what is not a number is skipped`() {
        assertEquals(listOf(1.0, 2.5, 3.0), points(Chart(values = "\$gold.close"), """{"close":[1,null,"2.5","n/a",3]}"""))
        assertEquals(listOf(10.0, 20.0), points(Chart(values = "\$gold.prices[*][1]"), """{"prices":[[1,10],[2,20]]}"""))
        assertEquals(listOf(2.0, 4.0), points(Chart(values = "\$gold.close * 2"), """{"close":[1,2]}"""))
        assertNull(points(Chart(values = "\$gold.close"), """{"close":[1]}"""))
        assertNull(points(Chart(values = "\$gold.close")))
    }

    @Test fun `a long line is thinned and still ends at the last value`() {
        val points = points(Chart(values = "\$gold.v"), """{"v":[${(1..999).joinToString()}, 5000]}""")!!
        assertEquals(60, points.size)
        assertEquals(5000.0, points.last(), 0.0)
        assertEquals((1..999).average(), points.dropLast(1).average(), 1.0)
        assertEquals(points.dropLast(1).sorted(), points.dropLast(1))
        assertEquals(60, points(Chart(values = "\$gold.v"), """{"v":[${(1..60).joinToString()}]}""")!!.size)
        assertEquals(60, points(Chart(values = "\$gold.v"), """{"v":[${(1..61).joinToString()}]}""")!!.size)
    }

    @Test fun `a tracked line shows the recorded days`() {
        val chart = Chart(track = "\$gold.price", days = 7)
        val key = template(chart).tracks.single().key
        val history = mapOf(key to listOf(Sample(now - 8 * day, 1.0), Sample(now - 6 * day, 2.0), Sample(now - day, 3.0), Sample(now, 4.0)))
        assertEquals(listOf(2.0, 3.0, 4.0), points(chart, history = history))
        assertEquals(listOf(3.0, 4.0), points(chart.copy(days = 1), history = history))
        assertNull(points(chart, """{"price":4}"""))
    }

    @Test fun `a preview makes up a line that ends at the current value`() {
        val chart = Chart(track = "\$gold.price")
        val made = points(chart, """{"price":384250.5}""", useSamples = true)!!
        assertEquals(384250.5, made.last(), 0.0)
        assertTrue(made.all { it in 350_000.0..400_000.0 })
        assertEquals(made, points(chart, """{"price":384250.5}""", useSamples = true))
        assertEquals(0.0, points(chart, """{"price":0}""", useSamples = true)!!.last(), 0.0)
        assertNull("Nothing to end at", points(chart, useSamples = true))
        val history = mapOf(template(chart).tracks.single().key to listOf(Sample(now - day, 1.0), Sample(now, 2.0)))
        assertEquals(listOf(1.0, 2.0), points(chart, """{"price":3}""", useSamples = true, history = history))
    }

    @Test fun `widgets that watch the same thing share a line`() {
        fun key(track: String = "\$gold.price", label: String = "Gold", url: String = "https://example.com", more: Map<String, Source> = emptyMap()) =
            template(Chart(track = track), label, url, more).tracks.single().key
        assertEquals(key(), key(label = "GOLD / OZ"))
        assertEquals(key(), key(more = mapOf("phone" to DeviceSource)))
        assertNotEquals(key(), key(track = "\$gold.high"))
        assertNotEquals(key(), key(url = "https://example.com/silver"))
        fun counter(id: String, goal: Double) = key(track = "\$c.value", more = mapOf("c" to CounterSource(id, goal)))
        assertEquals(counter("water", 8.0), counter("water", 9.0))
        assertNotEquals(counter("water", 8.0), counter("tea", 8.0))
    }

    @Test fun `only a single number is recorded`() {
        val source = """{"price":"12.5","all":[1,2],"text":"x"}"""
        fun tracked(expression: String): Double? {
            val template = template(Chart(track = expression))
            return Renderer.trackedValue(template, template.tracks.single(), data(source), format)
        }
        assertEquals(25.0, tracked("\$gold.price * 2")!!, 0.0)
        assertEquals(3.0, tracked("\$gold.all | sum")!!, 0.0)
        assertNull(tracked("\$gold.all"))
        assertNull(tracked("\$gold.text"))
        assertNull(tracked("\$gold.nope"))
    }

    @Test fun `cards that track the same value ask for one line, as long as the longest`() {
        fun card(days: Int, track: String = "\$gold.price") = MetricCard("x", "1", chart = Chart(track = track, days = days))
        val template = template(Chart()).copy(layout = DeckLayout(listOf(card(7), card(30), card(1, "\$gold.high"), TextCard("x"))))
        assertEquals(listOf("\$gold.price" to 30, "\$gold.high" to 1), template.tracks.map { it.expression to it.days })
    }
}
