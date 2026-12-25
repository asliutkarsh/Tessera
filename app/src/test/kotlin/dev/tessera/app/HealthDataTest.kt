package dev.tessera.app

import android.app.Application
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.aggregate.AggregationResultGroupedByDuration
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.time.TimeRangeFilter
import dev.tessera.app.FakeHealth.Companion.result
import dev.tessera.app.data.Access
import dev.tessera.app.data.HealthAccess
import dev.tessera.app.data.HealthReader
import dev.tessera.app.data.Sports
import dev.tessera.app.data.UnavailableException
import dev.tessera.core.HealthSource
import dev.tessera.core.HeartSource
import dev.tessera.core.SleepSource
import dev.tessera.core.StepsSource
import dev.tessera.core.WorkoutsSource
import dev.tessera.core.motion.Icons
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZonedDateTime

/** Health Connect as an app of its own, as it is before Android 14. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class HealthDataTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val now = ZonedDateTime.parse("2026-12-24T09:30:00+05:30[Asia/Kolkata]")
    private val health = FakeHealth()
    private val reader = HealthReader(app, { health }, { now })

    private fun moment(time: String): Instant = LocalDateTime.parse(time).atZone(now.zone).toInstant()
    private fun read(source: HealthSource): JsonObject? = runBlocking { reader.read(source) }
    private fun refusal(source: HealthSource) = assertThrows(UnavailableException::class.java) { read(source) }.message
    private fun JsonObject?.text(name: String) = this!![name]!!.jsonPrimitive.content
    private fun JsonObject?.item(i: Int) = this!!["items"]!!.jsonArray[i].jsonObject

    /** Only Health Connect itself can say which app wrote something. */
    private fun by(app: String) = Metadata.manualEntry().also {
        Metadata::class.java.getDeclaredField("dataOrigin").apply { isAccessible = true }.set(it, DataOrigin(app))
    }

    private fun night(start: String, end: String) = SleepSessionRecord(
        moment(start), null, moment(end), null, by("watch"),
        stages = listOf(
            SleepSessionRecord.Stage(moment(start), moment(end).minusSeconds(3600), SleepSessionRecord.STAGE_TYPE_DEEP),
            SleepSessionRecord.Stage(moment(end).minusSeconds(3600), moment(end), SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED),
        ),
    )

    private fun workout(start: String, end: String, type: Int, title: String? = null) =
        ExerciseSessionRecord(moment(start), null, moment(end), null, by("watch"), type, title)

    private fun during(start: String, end: String, metric: AggregateMetric<*>) =
        AggregateRequest(setOf(metric), TimeRangeFilter.between(moment(start), moment(end)), setOf(DataOrigin("watch")))

    @Test fun `nights come in pages and end up as one answer`() {
        FakeHealth.install(app)
        health.allowed = setOf(HealthAccess.SLEEP)
        health.records = listOf(night("2026-12-22T23:00", "2026-12-23T07:00"), night("2026-12-23T23:00", "2026-12-24T07:00"))
        val data = read(SleepSource())
        assertEquals(listOf("7.0", "7.0", "1.0"), listOf(data.text("value"), data.text("deep"), data.text("awake")))
        assertEquals(listOf("7.0", "7.0"), data!!["history"]!!.jsonArray.takeLast(2).map { it.jsonPrimitive.content })
        assertEquals("one question for each page", 2, health.asked.size)
    }

    @Test fun `the last beat counts, not the last record`() {
        FakeHealth.install(app)
        health.allowed = setOf(HealthAccess.PULSE, HealthAccess.RESTING)
        fun beat(time: String, bpm: Long) = HeartRateRecord.Sample(moment(time), bpm)
        health.records = listOf(
            HeartRateRecord(moment("2026-12-24T08:00"), null, moment("2026-12-24T08:01"), null, listOf(beat("2026-12-24T08:00", 90)), by("phone")),
            HeartRateRecord(moment("2026-12-24T00:00"), null, moment("2026-12-24T09:20"), null, listOf(beat("2026-12-24T03:00", 50), beat("2026-12-24T09:19", 71)), by("watch")),
        )
        val pulse = result(HeartRateRecord.BPM_MIN to 48L, HeartRateRecord.BPM_MAX to 121L, HeartRateRecord.BPM_AVG to 70L)
        val today = TimeRangeFilter.between(moment("2026-12-24T00:00"), now.toInstant())
        health.totals = mapOf(
            AggregateRequest(setOf(HeartRateRecord.BPM_MIN, HeartRateRecord.BPM_MAX, HeartRateRecord.BPM_AVG), today) to pulse,
            AggregateRequest(setOf(RestingHeartRateRecord.BPM_AVG), today) to result(RestingHeartRateRecord.BPM_AVG to 55L),
        )
        health.hours = listOf(8, 9).map { hour ->
            AggregationResultGroupedByDuration(if (hour == 8) result(by = null) else pulse, moment("2026-12-24T0$hour:00"), moment("2026-12-24T0$hour:30"), now.offset)
        }
        val data = read(HeartSource)
        assertEquals(listOf("71", "48", "121", "70", "55"), listOf("value", "low", "high", "average", "resting").map { data.text(it) })
        assertEquals("2026-12-24T09:19:00+05:30", data.text("time"))
        assertEquals("an hour without a watch is no hour with a pulse of 0", 1, data!!["hours"]!!.jsonArray.size)
    }

    @Test fun `a workout has the distance and the calories that somebody measured`() {
        FakeHealth.install(app)
        health.allowed = setOf(HealthAccess.SPORT, HealthAccess.DISTANCE, HealthAccess.CALORIES)
        health.records = listOf(
            workout("2026-12-24T07:00", "2026-12-24T07:32", ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, "Along the river"),
            workout("2026-12-23T18:00", "2026-12-23T18:50", ExerciseSessionRecord.EXERCISE_TYPE_YOGA, " "),
        )
        health.totals = mapOf(
            during("2026-12-24T07:00", "2026-12-24T07:32", DistanceRecord.DISTANCE_TOTAL) to result(DistanceRecord.DISTANCE_TOTAL to 5210.0),
            during("2026-12-24T07:00", "2026-12-24T07:32", TotalCaloriesBurnedRecord.ENERGY_TOTAL) to result(TotalCaloriesBurnedRecord.ENERGY_TOTAL to 312.4),
            during("2026-12-23T18:00", "2026-12-23T18:50", DistanceRecord.DISTANCE_TOTAL) to result(DistanceRecord.DISTANCE_TOTAL to 14.0),
            // Made up from the age, height and weight of nobody in particular.
            during("2026-12-23T18:00", "2026-12-23T18:50", TotalCaloriesBurnedRecord.ENERGY_TOTAL) to result(TotalCaloriesBurnedRecord.ENERGY_TOTAL to 54.0, by = null),
        )
        val data = read(WorkoutsSource())
        assertEquals("82", data.text("value"))
        assertEquals(listOf("Along the river", "run", "5.21", "312"), listOf("title", "icon", "distance", "calories").map { data.item(0).text(it) })
        assertEquals(setOf("title", "icon", "start", "end", "minutes"), data.item(1).keys)
        assertEquals("Yoga", data.item(1).text("title"))
    }

    @Test fun `what was not allowed is not asked for`() {
        FakeHealth.install(app)
        assertEquals("Allow Tessera to read your sport in the app", refusal(WorkoutsSource()))
        assertEquals(emptyList<Any>(), health.asked)
        health.allowed = setOf(HealthAccess.SPORT)
        health.records = listOf(workout("2026-12-24T07:00", "2026-12-24T07:32", ExerciseSessionRecord.EXERCISE_TYPE_RUNNING))
        assertEquals("Running", read(WorkoutsSource()).item(0).text("title"))
        assertEquals("only the workouts, and no distance or calories", 1, health.asked.size)
        health.allowed = emptySet()
        assertEquals("Allow Tessera to read your sport in the app", refusal(WorkoutsSource()))
    }

    @Test fun `a phone without Health Connect and one without data say what to do`() {
        assertEquals("Install or update the app Health Connect to see this", refusal(HeartSource))
        FakeHealth.install(app)
        health.allowed = setOf(HealthAccess.PULSE)
        assertTrue(refusal(HeartSource)!!.startsWith("Health Connect has no pulse from the last days"))
    }

    @Test @Config(sdk = [26]) fun `Android 8 has none at all`() {
        assertTrue(refusal(SleepSource())!!.startsWith("This phone has no Health Connect"))
        assertEquals(emptyList<String>(), Access.missing(app, listOf(SleepSource(), HeartSource, WorkoutsSource())))
    }

    @Test fun `no answer is not the same as no data`() {
        FakeHealth.install(app)
        health.allowed = setOf(HealthAccess.SLEEP)
        // The app is closed and may not read in the background, it has asked too often, or some app wrote a night without any length.
        listOf(SecurityException(), IllegalStateException("Quota"), java.io.IOException(), IllegalArgumentException(), UnsupportedOperationException()).forEach {
            health.failure = it
            assertNull(read(SleepSource()))
        }
    }

    @Test fun `each widget asks only for what it shows`() {
        FakeHealth.install(app)
        assertEquals(listOf(HealthAccess.SLEEP, HealthAccess.ALWAYS), Access.missing(app, listOf(SleepSource())))
        assertEquals(listOf(HealthAccess.PULSE, HealthAccess.RESTING, HealthAccess.ALWAYS), Access.missing(app, listOf(HeartSource)))
        assertEquals(listOf(HealthAccess.SPORT, HealthAccess.DISTANCE, HealthAccess.CALORIES, HealthAccess.ALWAYS), Access.missing(app, listOf(WorkoutsSource())))
        assertTrue(Access.missing(app, listOf(StepsSource())).none { "health" in it })
        health.allowed = setOf(HealthAccess.SLEEP)
        runCatching { read(SleepSource()) }
        assertEquals("what Health Connect said last", listOf(HealthAccess.ALWAYS), Access.missing(app, listOf(SleepSource())))
    }

    @Test fun `an older Health Connect knows nothing of the background`() {
        FakeHealth.install(app, version = 100_000)
        assertEquals(listOf(HealthAccess.SLEEP), Access.missing(app, listOf(SleepSource())))
    }

    @Test fun `every sport has a sign that drawings know`() {
        assertEquals(emptyList<String>(), Sports.ALL.values.map { it.second }.filter { it !in Icons.names })
        assertTrue(Sports.of(-1).second in Icons.names)
    }
}
