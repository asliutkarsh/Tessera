package dev.tessera.core

import dev.tessera.core.SleepStage.AWAKE
import dev.tessera.core.SleepStage.DEEP
import dev.tessera.core.SleepStage.LIGHT
import dev.tessera.core.SleepStage.REM
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

class HealthTest {
    private val kolkata = ZoneId.of("Asia/Kolkata")
    private val berlin = ZoneId.of("Europe/Berlin")

    /** Thursday, 24 December 2026, in the morning. */
    private val now = at("2026-12-24T09:30")

    private fun at(time: String, zone: ZoneId = kolkata): ZonedDateTime = LocalDateTime.parse(time).atZone(zone)
    private fun moment(time: String, zone: ZoneId = kolkata): Instant = at(time, zone).toInstant()
    private fun sleep(start: String, end: String, app: String = "watch", vararg stages: StageTime) = Sleep(app, moment(start), moment(end), stages.asList())
    private fun stage(stage: SleepStage, start: String, end: String) = StageTime(stage, moment(start), moment(end))
    private fun workout(start: String, end: String, title: String = "Running") = Workout("watch", title, "run", moment(start), moment(end))

    private fun JsonObject?.number(name: String) = this!![name]!!.jsonPrimitive.double
    private fun JsonObject?.text(name: String) = this!![name]!!.jsonPrimitive.content
    private fun JsonObject?.numbers(name: String) = this!![name]!!.jsonArray.map { it.jsonPrimitive.double }
    private fun JsonObject?.list(name: String) = this!![name]!!.jsonArray.map(JsonElement::jsonObject)

    @Test fun `a night belongs to the morning it ends in, and only the time asleep counts`() {
        val night = Health.sleep(
            listOf(
                sleep(
                    "2026-12-23T23:00", "2026-12-24T07:00", "watch",
                    stage(LIGHT, "2026-12-23T23:00", "2026-12-24T01:00"), stage(DEEP, "2026-12-24T01:00", "2026-12-24T03:00"),
                    stage(AWAKE, "2026-12-24T03:00", "2026-12-24T03:30"), stage(REM, "2026-12-24T03:30", "2026-12-24T05:00"),
                    stage(LIGHT, "2026-12-24T05:00", "2026-12-24T07:00"),
                ),
                sleep("2026-12-21T23:30", "2026-12-22T06:30"),
            ),
            now,
        )
        assertEquals(7.5, night.number("value"), 0.001)
        assertEquals(listOf(4.0, 2.0, 1.5, 0.5), listOf("light", "deep", "rem", "awake").map { night.number(it) })
        assertEquals("2026-12-23T23:00:00+05:30", night.text("start"))
        assertEquals("2026-12-24T07:00:00+05:30", night.text("end"))
        assertEquals(listOf(0.0, 0.0, 0.0, 0.0, 7.0, 0.0, 7.5), night.numbers("history"))
        assertEquals(listOf("light", "deep", "awake", "rem", "light"), night.list("stages").map { it.text("stage") })
        assertEquals(listOf(0.0, 0.25, 0.5, 0.5625, 0.75), night.list("stages").map { it.number("from") })
        assertEquals(1.0, night.list("stages").last().number("to"), 0.0)
    }

    @Test fun `without stages there is a length and nothing about how it was`() {
        val night = Health.sleep(listOf(sleep("2026-12-23T23:10", "2026-12-24T06:33")), now)!!
        assertEquals(setOf("value", "start", "end", "history"), night.keys)
        // 7 hours and 23 minutes, also for a drawing that cuts off instead of rounding.
        assertEquals(23, ((night.number("value") - 7) * 60).toInt())
    }

    @Test fun `what the stages leave open counts as sleep but is not drawn as one`() {
        val night = Health.sleep(
            listOf(sleep("2026-12-24T00:00", "2026-12-24T08:00", "watch", stage(DEEP, "2026-12-24T02:00", "2026-12-24T03:00"), stage(DEEP, "2026-12-24T03:00", "2026-12-24T04:00"))),
            now,
        )
        assertEquals(8.0, night.number("value"), 0.0)
        assertEquals(2.0, night.number("deep"), 0.0)
        assertTrue("rem" !in night!! && "awake" !in night)
        // The two that touch are one.
        assertEquals(listOf(0.25 to 0.5), night.list("stages").map { it.number("from") to it.number("to") })
    }

    @Test fun `a broken night is one night and naps are none`() {
        val night = Health.sleep(
            listOf(
                sleep("2026-12-23T14:00", "2026-12-23T15:30"),
                sleep("2026-12-23T20:15", "2026-12-23T20:50"),
                sleep("2026-12-23T22:30", "2026-12-24T01:30"),
                sleep("2026-12-24T03:30", "2026-12-24T06:30"),
            ),
            now,
        )
        assertEquals(6.0, night.number("value"), 0.0)
        assertEquals("2026-12-23T22:30:00+05:30", night.text("start"))
        assertEquals(listOf(0.0, 6.0), night.numbers("history").takeLast(2))
    }

    @Test fun `somebody who works at night sleeps by day`() {
        val day = Health.sleep(listOf(sleep("2026-12-23T09:15", "2026-12-23T11:30"), sleep("2026-12-23T12:00", "2026-12-23T16:00")), at("2026-12-23T18:00"))
        assertEquals(6.25, day.number("value"), 0.0)
    }

    @Test fun `two apps that saw the same night do not double it`() {
        val watch = sleep("2026-12-23T23:05", "2026-12-24T06:50", "watch", stage(DEEP, "2026-12-24T01:00", "2026-12-24T03:00"))
        val phone = sleep("2026-12-23T22:30", "2026-12-24T07:15", "phone")
        assertEquals(7.75, Health.sleep(listOf(phone, watch), now).number("value"), 0.0)
        // It was only put on in the morning.
        val late = sleep("2026-12-24T05:00", "2026-12-24T07:00", "watch", stage(LIGHT, "2026-12-24T05:00", "2026-12-24T07:00"))
        assertEquals(8.75, Health.sleep(listOf(late, phone), now).number("value"), 0.0)
        // One app may write the same night twice as well.
        assertEquals(8.75, Health.sleep(listOf(phone, sleep("2026-12-23T23:00", "2026-12-24T07:00", "phone")), now).number("value"), 0.0)
    }

    @Test fun `stages that overlap are counted once`() {
        val night = Health.sleep(
            listOf(sleep("2026-12-24T00:00", "2026-12-24T06:00", "watch", stage(LIGHT, "2026-12-24T00:00", "2026-12-24T04:00"), stage(AWAKE, "2026-12-24T03:00", "2026-12-24T05:00"))),
            now,
        )
        assertEquals(listOf(5.0, 4.0, 1.0), listOf("value", "light", "awake").map { night.number(it) })
    }

    @Test fun `an hour that the clocks skip or repeat is slept as long as it lasts`() {
        fun hours(start: String, end: String) =
            Health.sleep(listOf(Sleep("watch", moment(start, berlin), moment(end, berlin))), ZonedDateTime.ofInstant(moment(end, berlin), berlin).plusHours(1)).number("value")
        assertEquals(7.0, hours("2026-03-28T23:00", "2026-03-29T07:00"), 0.0)
        assertEquals(9.0, hours("2026-10-24T23:00", "2026-10-25T07:00"), 0.0)
    }

    @Test fun `last night is not one from days ago`() {
        val old = listOf(sleep("2026-12-19T23:00", "2026-12-20T06:00"))
        val data = Health.sleep(old, now)!!
        assertEquals(setOf("history"), data.keys)
        assertEquals(listOf(0.0, 0.0, 7.0, 0.0, 0.0, 0.0, 0.0), data.numbers("history"))
        // Before anybody has slept today, it is the one before, which is then the last in the row.
        assertEquals(7.0, Health.sleep(old, at("2026-12-21T01:00")).numbers("history").last(), 0.0)
        assertNull(Health.sleep(old, at("2026-12-30T09:00")))
        assertNull(Health.sleep(emptyList(), now))
    }

    @Test fun `a week of sport starts on Monday, and history has the last seven days`() {
        val sport = Health.workouts(
            Health.distinct(
                listOf(
                    workout("2026-12-17T18:00", "2026-12-17T18:30"),
                    workout("2026-12-20T10:00", "2026-12-20T11:00"),
                    workout("2026-12-21T07:00", "2026-12-21T07:45"),
                    workout("2026-12-23T23:40", "2026-12-24T00:20"),
                ),
            ),
            now,
        )
        assertEquals(listOf(85.0, 2.0), listOf("value", "count").map { sport.number(it) })
        assertEquals(listOf(0.0, 0.0, 60.0, 45.0, 0.0, 20.0, 20.0), sport.numbers("history"))
        assertEquals(listOf("2026-12-23T23:40:00+05:30", "2026-12-21T07:00:00+05:30"), sport.list("items").take(2).map { it.text("start") })
        assertEquals(40, sport.list("items").first()["minutes"]!!.jsonPrimitive.int)
    }

    @Test fun `a run that watch and phone both wrote down is one run`() {
        val sport = Health.workouts(
            Health.distinct(
                listOf(
                    workout("2026-12-24T07:02", "2026-12-24T07:30", "Phone"),
                    workout("2026-12-24T07:00", "2026-12-24T07:32", "Watch"),
                    workout("2026-12-24T07:32", "2026-12-24T07:50", "Stretching"),
                    workout("2026-12-24T08:00", "2026-12-24T08:00", "By mistake"),
                ),
            ),
            now,
        )
        assertEquals(listOf("Stretching", "Watch"), sport.list("items").map { it.text("title") })
        assertEquals(50.0, sport.number("value"), 0.0)
    }

    @Test fun `distance and calories are only there when they are known`() {
        val run = workout("2026-12-24T07:00", "2026-12-24T07:32")
        val items = Health.workouts(listOf(run.copy(distance = 5.2149, calories = 311.6), run), now).list("items")
        assertEquals(listOf(5.21, 312.0), listOf(items[0].number("distance"), items[0].number("calories")))
        assertTrue("distance" !in items[1] && "calories" !in items[1])
        assertNull(Health.workouts(emptyList(), now))
    }

    @Test fun `a pulse without a day around it has no lowest and highest`() {
        val last = moment("2026-12-23T22:00") to 64L
        val alone = Health.heart(last, null, null, emptyList(), kolkata)!!
        assertEquals(setOf("value", "time", "hours"), alone.keys)
        assertEquals("2026-12-23T22:00:00+05:30", alone.text("time"))
        val day = Health.heart(last, Pulse(50, 130, 72), 56, listOf(moment("2026-12-24T09:00") to Pulse(60, 70, 65), moment("2026-12-24T08:00") to Pulse(61, 71, 66)), kolkata)
        assertEquals(listOf(50.0, 130.0, 72.0, 56.0), listOf("low", "high", "average", "resting").map { day.number(it) })
        assertEquals(listOf(66.0, 65.0), day.list("hours").map { it.number("average") })
        assertNull(Health.heart(null, null, 56, emptyList(), kolkata))
    }

    @Test fun `what is read has the names that the examples have`() {
        val run = workout("2026-12-24T07:00", "2026-12-24T07:32").copy(distance = 5.0, calories = 300.0)
        val night = sleep(
            "2026-12-23T23:00", "2026-12-24T07:00", "watch", stage(LIGHT, "2026-12-23T23:00", "2026-12-24T01:00"),
            stage(DEEP, "2026-12-24T01:00", "2026-12-24T03:00"), stage(REM, "2026-12-24T03:00", "2026-12-24T04:00"), stage(AWAKE, "2026-12-24T04:00", "2026-12-24T05:00"),
        )
        val pulse = Pulse(50, 130, 72)
        fun names(element: JsonElement?): Set<String> = element!!.jsonObject.keys - "goal"
        val sport = Health.workouts(listOf(run), now)
        assertEquals(names(WorkoutsSource().sampleData), names(sport))
        assertEquals(names(WorkoutsSource().sampleData!!.jsonObject["items"]!!.jsonArray[0]), names(sport.list("items")[0]))
        val sleep = Health.sleep(listOf(night), now)
        assertEquals(names(SleepSource().sampleData), names(sleep))
        assertEquals(names(SleepSource().sampleData!!.jsonObject["stages"]!!.jsonArray[0]), names(sleep.list("stages")[0]))
        val heart = Health.heart(moment("2026-12-24T09:00") to 60, pulse, 55, listOf(moment("2026-12-24T09:00") to pulse), kolkata)
        assertEquals(names(HeartSource.sampleData), names(heart))
        assertEquals(names(HeartSource.sampleData!!.jsonObject["hours"]!!.jsonArray[0]), names(heart.list("hours")[0]))
    }
}
