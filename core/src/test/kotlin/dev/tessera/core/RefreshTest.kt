package dev.tessera.core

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
}
