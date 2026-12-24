package dev.tessera.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshTest {
    private val text = TextCard("x")
    private fun rest(minutes: Int) = WidgetTemplate(name = "T", sources = mapOf("a" to RestSource("https://a.example/x", refreshMinutes = minutes)), layout = text)

    @Test fun wakesAsOftenAsTheMostFrequentWidget() {
        assertNull(RefreshPlanner.periodMinutes(emptyList()))
        assertNull(RefreshPlanner.periodMinutes(listOf(WidgetTemplate(name = "T", layout = text))))
        assertEquals(60L, RefreshPlanner.periodMinutes(listOf(rest(360), rest(60))))
        assertEquals(20L, RefreshPlanner.periodMinutes(listOf(rest(60), WidgetTemplate(name = "D", layout = DeckLayout(listOf(text, text), rotateMinutes = 20)))))
    }

    @Test fun dueAllowsForEarlyRuns() {
        val start = 1_000_000_000L
        assertTrue(RefreshPlanner.isDue(30, null, start))
        assertFalse(RefreshPlanner.isDue(30, start, start + 15 * 60_000))
        assertTrue(RefreshPlanner.isDue(30, start, start + 29 * 60_000))
        assertTrue("clock went backwards", RefreshPlanner.isDue(30, start, start - 1))
    }

    @Test fun cacheKeyDependsOnTheRequestOnly() {
        val source = RestSource("https://a.example", mapOf("A" to "1", "B" to "2"))
        assertEquals(source.cacheKey, source.copy(headers = mapOf("B" to "2", "A" to "1"), refreshMinutes = 99).cacheKey)
        assertNotEquals(source.cacheKey, source.copy(headers = mapOf("A" to "other", "B" to "2")).cacheKey)
    }

    @Test fun hostsListsEverywhereTheWidgetConnects() {
        val template = rest(30).copy(layout = DeckLayout(listOf(PhotoCard("https://img.example/{{ $.id }}.jpg"), PhotoCard("local:abc"))))
        assertEquals(setOf("a.example", "img.example"), template.hosts)
    }

    private fun with(vararg sources: Source) = WidgetTemplate(name = "T", sources = sources.mapIndexed { i, it -> "s$i" to it }.toMap(), layout = text)

    @Test fun countersNeedNoWakingButStepsAndTheCalendarDo() {
        assertNull(RefreshPlanner.periodMinutes(listOf(with(CounterSource("water"), StaticSource(JsonNull)))))
        listOf(StepsSource(), CalendarSource(), DeviceSource).forEach {
            assertEquals(15L, RefreshPlanner.periodMinutes(listOf(with(it, FeedSource("https://a.example/f")))))
        }
        assertEquals(60L, RefreshPlanner.periodMinutes(listOf(with(WeatherSource("Pune")))))
    }

    @Test fun midnightMattersToWhatIsCountedByTheDay() {
        listOf(CounterSource("a"), CounterSource("a", resets = CounterReset.WEEKLY), StepsSource(), CalendarSource())
            .forEach { assertTrue("$it", with(it).changesAtMidnight) }
        listOf(CounterSource("a", resets = CounterReset.NEVER), StaticSource(JsonNull), WeatherSource("Pune"), DeviceSource)
            .forEach { assertFalse("$it", with(it).changesAtMidnight) }
    }

    @Test fun everyKindOfRequestHasItsOwnCacheKey() {
        val sources = listOf(
            RestSource("https://a.example"), FeedSource("https://a.example"),
            WeatherSource("Pune"), WeatherSource("Pune", Units.IMPERIAL), WeatherSource("Paris"),
        )
        assertEquals(sources.size, sources.map { it.cacheKey }.toSet().size)
        assertEquals(WeatherSource("Pune").cacheKey, WeatherSource(" pune", refreshMinutes = 90).cacheKey)
    }

    @Test fun hostsAreReadTheWayTheyAreConnectedTo() {
        val sources = with(RestSource("https://b.example\\@fake.example/?k={{ secret.k }}"), FeedSource("https://feeds.example:8443/x"), WeatherSource("Pune"))
        assertEquals(setOf("b.example", "feeds.example", "geocoding-api.open-meteo.com", "api.open-meteo.com"), sources.hosts)

        fun photo(image: String) = with(StaticSource(Json.parseToJsonElement("""{ "host": "own.example" }"""))).copy(layout = PhotoCard(image)).hosts
        assertEquals(setOf("evil.example"), photo("https://img.example@evil.example/{{ $.id }}.jpg"))
        assertEquals("built from the template's own values", setOf("own.example"), photo("https://{{ $.host }}/a.jpg"))
    }
}
