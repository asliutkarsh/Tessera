package dev.tessera.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshTest {
    private fun rest(minutes: Int) = RestSource("https://a.example/x", refreshMinutes = minutes)

    @Test fun wakesAsOftenAsTheMostFrequentSource() {
        assertNull(RefreshPlanner.periodMinutes(emptyList()))
        assertEquals(60L, RefreshPlanner.periodMinutes(listOf(rest(360), rest(60))))
        assertEquals("WorkManager goes no lower", 15L, RefreshPlanner.periodMinutes(listOf(rest(1))))
    }

    @Test fun countersNeedNoWakingButStepsAndTheCalendarDo() {
        assertNull(RefreshPlanner.periodMinutes(listOf(CounterSource())))
        listOf(StepsSource(), CalendarSource(), DeviceSource).forEach {
            assertEquals(15L, RefreshPlanner.periodMinutes(listOf(it, FeedSource("https://a.example/f"))))
        }
        assertEquals(60L, RefreshPlanner.periodMinutes(listOf(WeatherSource("Pune"))))
    }

    @Test fun dueAllowsForEarlyRuns() {
        val start = 1_000_000_000L
        assertTrue(RefreshPlanner.isDue(30, null, start))
        assertFalse(RefreshPlanner.isDue(30, start, start + 15 * 60_000))
        assertTrue(RefreshPlanner.isDue(30, start, start + 29 * 60_000))
        assertFalse("an AI may write 0", RefreshPlanner.isDue(0, start, start + 5 * 60_000))
        assertTrue("clock went backwards", RefreshPlanner.isDue(30, start, start - 1))
    }

    @Test fun everyKindOfRequestHasItsOwnCacheKey() {
        val sources = listOf(
            RestSource("https://a.example"), FeedSource("https://a.example"),
            WeatherSource("Pune"), WeatherSource("Pune", Units.IMPERIAL), WeatherSource("Paris"),
        )
        assertEquals(sources.size, sources.map { it.cacheKey }.toSet().size)
        assertEquals(WeatherSource("Pune").cacheKey, WeatherSource(" pune", refreshMinutes = 90).cacheKey)
        val source = RestSource("https://a.example", mapOf("A" to "1", "B" to "2"))
        assertEquals(source.cacheKey, source.copy(headers = mapOf("B" to "2", "A" to "1"), refreshMinutes = 99).cacheKey)
        assertNotEquals(source.cacheKey, source.copy(headers = mapOf("A" to "other", "B" to "2")).cacheKey)
    }
}
