package dev.tessera.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class CountersTest {
    private val thursday = LocalDate.of(2026, 12, 24)
    private fun json(text: String) = Json.parseToJsonElement(text)

    private fun daily(goal: Double?, vararg counts: Double?): JsonObject {
        val entries = counts.reversed().mapIndexedNotNull { ago, count -> count?.let { thursday.minusDays(ago.toLong()) to it } }.toMap()
        return Counters.data(goal, CounterReset.DAILY, entries, thursday)
    }

    @Test fun `periods start on the day, on Monday and on the first`() {
        assertEquals(thursday, Counters.period(CounterReset.DAILY, thursday))
        assertEquals(LocalDate.of(2026, 12, 21), Counters.period(CounterReset.WEEKLY, thursday))
        assertEquals(LocalDate.of(2026, 12, 28), Counters.period(CounterReset.WEEKLY, LocalDate.of(2027, 1, 3)))
        assertEquals(LocalDate.of(2026, 12, 1), Counters.period(CounterReset.MONTHLY, thursday))
        assertEquals(Counters.period(CounterReset.NEVER, thursday), Counters.period(CounterReset.NEVER, thursday.plusYears(3)))
    }

    @Test fun `today does not break a streak before it is over`() {
        assertEquals(
            json("""{"value":3,"goal":8,"left":5,"streak":2,"best":2,"history":[2,8,8,3]}"""),
            daily(8.0, 2.0, 8.0, 8.0, 3.0),
        )
        assertEquals(json("""{"value":9,"goal":8,"left":0,"streak":3,"best":3,"history":[2,8,8,9]}"""), daily(8.0, 2.0, 8.0, 8.0, 9.0))
        assertEquals(json("0"), daily(8.0, 8.0, 8.0, 2.0, 3.0)["streak"])
    }

    @Test fun `days without an entry are zeros and end a streak`() {
        assertEquals(json("""{"value":0,"streak":0,"best":2,"history":[1,1,0,0]}"""), daily(null, 1.0, 1.0, null, null))
        assertEquals(json("""{"value":0,"streak":0,"best":0,"history":[0]}"""), daily(null))
    }

    @Test fun `the longest streak can be older than the history`() {
        val data = daily(null, *Array(40) { 1.0 }, null, 1.0, 1.0)
        assertEquals(json("40"), data["best"])
        assertEquals(json("2"), data["streak"])
        assertEquals(30, (data["history"] as List<*>).size)
    }

    @Test fun `weeks and months follow on from each other`() {
        fun streak(resets: CounterReset, vararg days: String) =
            Counters.data(null, resets, days.associate { LocalDate.parse(it) to 1.0 }, thursday)["streak"]
        assertEquals(json("3"), streak(CounterReset.WEEKLY, "2026-12-07", "2026-12-14", "2026-12-21"))
        assertEquals(json("2"), streak(CounterReset.MONTHLY, "2026-09-01", "2026-11-01", "2026-12-01"))
        assertEquals(json("1"), streak(CounterReset.NEVER, "1970-01-01"))
    }

    @Test fun `entries from another kind of period or from the future are ignored`() {
        val entries = mapOf(Counters.period(CounterReset.NEVER, thursday) to 99.0, thursday to 2.0, thursday.plusDays(1) to 5.0)
        assertEquals(json("""{"value":2,"streak":1,"best":1,"history":[2]}"""), Counters.data(null, CounterReset.DAILY, entries, thursday))
        assertEquals(json("99"), Counters.data(null, CounterReset.NEVER, entries, thursday)["value"])
    }

    @Test fun `numbers stay clean`() {
        assertEquals(1.0, (1..10).fold(0.0) { sum, _ -> Counters.apply(sum, 0.1) }, 0.0)
        assertEquals(0.3, Counters.apply(0.1, 0.2), 0.0)
        assertEquals(0.0, Counters.apply(2.0, -5.0), 0.0)
        assertEquals(0.0, Counters.apply(2.0, null), 0.0)
        assertEquals(2.0, Counters.apply(2.0, Double.NaN), 0.0)
        assertEquals(3.0, Counters.apply(Double.NaN, 3.0), 0.0)
        assert(Counters.apply(Double.MAX_VALUE, Double.MAX_VALUE).isFinite())
        assertEquals("""{"value":100,"goal":2.5,"left":0,"streak":1,"best":1,"history":[100]}""", daily(2.5, 100.0).toString())
        assertEquals("""{"value":0.25,"goal":2.5,"left":2.25,"streak":0,"best":0,"history":[0.25]}""", daily(2.5, 0.25).toString())
    }

    @Test fun `steps start again when the phone does`() {
        val start = StepReading(5_000, 1_000_000_000)
        assertEquals(0, Steps.taken(null, start))
        assertEquals(300, Steps.taken(start, StepReading(5_300, start.bootedAt + 4_000)))
        assertEquals(120, Steps.taken(start, StepReading(120, start.bootedAt + 3_600_000)))
        assertEquals("walked more than before the restart", 6_000, Steps.taken(start, StepReading(6_000, start.bootedAt + 3_600_000)))
        assertEquals("the clock was set back", 300, Steps.taken(start, StepReading(5_300, start.bootedAt - 3_600_000)))
        assertEquals(0, Steps.taken(start, start))
    }
}
