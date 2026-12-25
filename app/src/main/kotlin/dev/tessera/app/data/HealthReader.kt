package dev.tessera.app.data

import android.content.Context
import android.os.RemoteException
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import dev.tessera.core.Health
import dev.tessera.core.HealthSource
import dev.tessera.core.HeartSource
import dev.tessera.core.Pulse
import dev.tessera.core.Sleep
import dev.tessera.core.SleepSource
import dev.tessera.core.SleepStage
import dev.tessera.core.StageTime
import dev.tessera.core.Workout
import dev.tessera.core.WorkoutsSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.time.Duration
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** The sources that come from Health Connect: `sleep`, `heart` and `workouts`. Reads only, and only what the source shows. */
class HealthReader(
    private val context: Context,
    private val connect: () -> HealthConnectClient = { HealthConnectClient.getOrCreate(context) },
    private val now: () -> ZonedDateTime = ZonedDateTime::now,
) {
    /** Null when Health Connect does not answer now, as it does while the app is closed and may only read when it is open. */
    suspend fun read(source: HealthSource): JsonObject? {
        if (!HealthAccess.isPossible(context)) throw UnavailableException("This phone has no Health Connect, which is where sleep, pulse and sport come from")
        if (HealthAccess.needsApp(context)) throw UnavailableException("Install or update the app Health Connect to see this")
        return try {
            withTimeoutOrNull(TIMEOUT_MILLIS) {
                val client = connect()
                val allowed = HealthAccess.look(client)
                if (HealthAccess.main(source) !in allowed) throw UnavailableException("Allow Tessera to read your ${name(source)} in the app")
                when (source) {
                    is SleepSource -> client.sleep()
                    is HeartSource -> client.pulse(allowed)
                    is WorkoutsSource -> client.sport(allowed)
                } ?: throw UnavailableException("Health Connect has no ${name(source)} from the last days. Let your watch or its app share it with Health Connect")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: RemoteException) {
            null
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            // It may not read now, has asked too often, or another app wrote something that the library does not accept, such as a
            // night without any length. None of that may keep the other widgets from getting their data.
            null
        }
    }

    private fun name(source: HealthSource) = when (source) {
        is SleepSource -> "sleep"
        is HeartSource -> "pulse"
        is WorkoutsSource -> "sport"
    }

    private suspend fun HealthConnectClient.sleep(): JsonObject? {
        val now = now()
        // The first of the seven nights may be one that ended yesterday a week ago, and began the evening before.
        val sleeps = all<SleepSessionRecord>(now.minusDays(Health.DAYS + 2L), now).map { record ->
            Sleep(
                app = record.metadata.dataOrigin.packageName,
                start = record.startTime,
                end = record.endTime,
                stages = record.stages.mapNotNull { stage -> STAGES[stage.stage]?.let { StageTime(it, stage.startTime, stage.endTime) } },
            )
        }
        return Health.sleep(sleeps, now)
    }

    private suspend fun HealthConnectClient.pulse(allowed: Set<String>): JsonObject? {
        val now = now()
        val yesterday = now.minusDays(1)
        // One of them can hold a whole day, so the one that began last need not have the last reading.
        val latest = readRecords(ReadRecordsRequest<HeartRateRecord>(between(yesterday.minusDays(1), now), ascendingOrder = false, pageSize = 20)).records
            .flatMap { it.samples }.filter { it.time > yesterday.toInstant() && it.time <= now.toInstant() }.maxByOrNull { it.time }
        val today = now.toLocalDate().atStartOfDay(now.zone)
        val beats = setOf(HeartRateRecord.BPM_MIN, HeartRateRecord.BPM_MAX, HeartRateRecord.BPM_AVG)
        val hour = now.truncatedTo(ChronoUnit.HOURS)
        return Health.heart(
            last = latest?.let { it.time to it.beatsPerMinute },
            today = aggregate(AggregateRequest(beats, between(today, now))).pulse(),
            resting = if (HealthAccess.RESTING !in allowed) null else aggregate(AggregateRequest(setOf(RestingHeartRateRecord.BPM_AVG), between(today, now)))[RestingHeartRateRecord.BPM_AVG],
            hours = aggregateGroupByDuration(AggregateGroupByDurationRequest(beats, between(hour.minusHours(23), now), Duration.ofHours(1)))
                .mapNotNull { slice -> slice.result.pulse()?.let { slice.startTime to it } },
            zone = now.zone,
        )
    }

    private fun AggregationResult.pulse(): Pulse? {
        return Pulse(
            low = this[HeartRateRecord.BPM_MIN] ?: return null,
            high = this[HeartRateRecord.BPM_MAX] ?: return null,
            average = this[HeartRateRecord.BPM_AVG] ?: return null,
        )
    }

    private suspend fun HealthConnectClient.sport(allowed: Set<String>): JsonObject? {
        val now = now()
        val workouts = Health.distinct(
            all<ExerciseSessionRecord>(now.minusDays(PAST_DAYS), now).map { record ->
                val (name, icon) = Sports.of(record.exerciseType)
                Workout(record.metadata.dataOrigin.packageName, record.title?.trim().orEmpty().ifEmpty { name }, icon, record.startTime, record.endTime)
            },
        )
        val shown = workouts.take(Health.MAX_WORKOUTS).map {
            it.copy(
                distance = if (HealthAccess.DISTANCE in allowed) distance(it) else null,
                calories = if (HealthAccess.CALORIES in allowed) calories(it) else null,
            )
        }
        return Health.workouts(shown + workouts.drop(shown.size), now)
    }

    /** In kilometres. The few steps between two exercises are not worth telling. */
    private suspend fun HealthConnectClient.distance(workout: Workout): Double? =
        aggregate(during(workout, DistanceRecord.DISTANCE_TOTAL))[DistanceRecord.DISTANCE_TOTAL]?.inKilometers?.takeIf { it >= 0.1 }

    private suspend fun HealthConnectClient.calories(workout: Workout): Double? {
        val result = aggregate(during(workout, TotalCaloriesBurnedRecord.ENERGY_TOTAL))
        // When nobody measured anything, Health Connect makes up a number from an average body.
        return if (result.dataOrigins.isEmpty()) null else result[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.inKilocalories?.takeIf { it >= 1 }
    }

    /** What the app that wrote the workout says about it. Another one may have counted the same way too. */
    private fun during(workout: Workout, metric: AggregateMetric<*>) =
        AggregateRequest(setOf(metric), TimeRangeFilter.between(workout.start, workout.end), setOf(DataOrigin(workout.app)))

    private suspend inline fun <reified T : Record> HealthConnectClient.all(from: ZonedDateTime, until: ZonedDateTime): List<T> = buildList {
        var page: String? = null
        do {
            val response = readRecords(ReadRecordsRequest<T>(between(from, until), pageToken = page))
            addAll(response.records)
            page = response.pageToken
        } while (!page.isNullOrEmpty())
    }

    private fun between(from: ZonedDateTime, until: ZonedDateTime) = TimeRangeFilter.between(from.toInstant(), until.toInstant())

    private companion object {
        const val TIMEOUT_MILLIS = 15_000L

        /** Health Connect shows an app nothing that is much older. */
        const val PAST_DAYS = 30L

        /** The other kinds only say that somebody slept, not how. */
        val STAGES = mapOf(
            SleepSessionRecord.STAGE_TYPE_DEEP to SleepStage.DEEP,
            SleepSessionRecord.STAGE_TYPE_REM to SleepStage.REM,
            SleepSessionRecord.STAGE_TYPE_LIGHT to SleepStage.LIGHT,
            SleepSessionRecord.STAGE_TYPE_AWAKE to SleepStage.AWAKE,
            SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED to SleepStage.AWAKE,
            SleepSessionRecord.STAGE_TYPE_OUT_OF_BED to SleepStage.AWAKE,
        )
    }
}
