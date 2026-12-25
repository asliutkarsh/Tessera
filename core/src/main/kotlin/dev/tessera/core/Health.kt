package dev.tessera.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.ceil
import kotlin.math.roundToLong

/** The word that drawings know each one by. */
enum class SleepStage(val word: String) { DEEP("deep"), REM("rem"), LIGHT("light"), AWAKE("awake") }

class StageTime(val stage: SleepStage, val start: Instant, val end: Instant)

/** What one [app] wrote about a sleep. Without [stages], all that is known is when it was. */
class Sleep(val app: String, val start: Instant, val end: Instant, val stages: List<StageTime> = emptyList())

data class Workout(
    val app: String,
    val title: String,
    val icon: String,
    val start: Instant,
    val end: Instant,
    /** In kilometres. */
    val distance: Double? = null,
    val calories: Double? = null,
)

/** Beats per minute over some time. */
class Pulse(val low: Long, val high: Long, val average: Long)

/** Turns what was written into Health Connect into what a [HealthSource] shows. Null when there is nothing to show. */
object Health {
    const val DAYS = 7
    const val MAX_WORKOUTS = 10

    /** Two sleeps this close together are one with a short break. */
    private val BREAK = Duration.ofHours(1)

    /** Somebody who lies awake for longer than that has two nights. */
    private val AWAKE_AT_NIGHT = Duration.ofHours(3)
    private val NAP = Duration.ofHours(3)
    private const val MORNING = 9
    private const val EVENING = 21

    fun sleep(sleeps: List<Sleep>, now: ZonedDateTime): JsonObject? {
        val nights = sleeps.groupBy { it.app }.values
            // Naps go in between, so that one in the evening does not become the start of the night.
            .flatMap { of -> join(join(of.map { Night(listOf(it)) }, BREAK).filterNot { it.isNap(now.zone) }, AWAKE_AT_NIGHT) }
            .groupBy { it.end.atZone(now.zone).toLocalDate() }
            .mapValues { (_, nights) -> choose(nights) }
        val today = now.toLocalDate()
        // An older one is not what anybody would call the last night.
        val last = listOf(today, today.minusDays(1)).firstOrNull { it in nights }
        val history = days(last ?: today).map { nights[it]?.asleep ?: 0 }
        if (history.all { it == 0L }) return null
        return buildJsonObject {
            nights[last]?.let { show(it, now.zone) }
            putJsonArray("history") { history.forEach { add(hours(it)) } }
        }
    }

    private fun JsonObjectBuilder.show(night: Night, zone: ZoneId) {
        put("value", hours(night.asleep))
        put("start", iso(night.start, zone))
        put("end", iso(night.end, zone))
        night.stages.groupBy { it.stage }.forEach { (stage, times) -> put(stage.word, hours(times.sumOf { seconds(it.start, it.end) })) }
        if (night.stages.all { it.stage == SleepStage.AWAKE }) return
        val length = seconds(night.start, night.end).toDouble()
        putJsonArray("stages") {
            night.stages.forEach {
                add(buildJsonObject {
                    put("stage", it.stage.word)
                    put("from", seconds(night.start, it.start) / length)
                    put("to", seconds(night.start, it.end) / length)
                })
            }
        }
    }

    /** Sleeps of one app that belong together, the first one first. */
    private class Night(val sleeps: List<Sleep>) {
        val start = sleeps.first().start
        val end = sleeps.maxOf { it.end }

        /** One after the other, even where two were written about the same minutes. */
        val stages = sleeps.flatMap { it.stages }.sortedBy { it.start }.fold(emptyList<StageTime>()) { done, next ->
            val before = done.lastOrNull()
            val from = maxOf(next.start, before?.end ?: next.start)
            when {
                from >= next.end -> done
                before?.stage == next.stage && before.end == from -> done.dropLast(1) + StageTime(next.stage, before.start, next.end)
                else -> done + StageTime(next.stage, from, next.end)
            }
        }

        /** In seconds. What no stage says anything about counts, as it does in Health Connect itself. */
        val asleep = covered(sleeps.map { it.start to it.end }) - stages.filter { it.stage == SleepStage.AWAKE }.sumOf { seconds(it.start, it.end) }

        /** Whoever works at night sleeps by day too, but for longer. */
        fun isNap(zone: ZoneId): Boolean {
            val from = start.atZone(zone)
            val evening = from.toLocalDate().atTime(EVENING, 0).atZone(zone)
            return Duration.between(start, end) < NAP && from.hour >= MORNING && end <= evening.toInstant()
        }
    }

    private fun join(nights: List<Night>, gap: Duration): List<Night> = nights.sortedBy { it.start }.fold(emptyList()) { joined, next ->
        val before = joined.lastOrNull()
        if (before == null || Duration.between(before.end, next.start) > gap) joined + next
        else joined.dropLast(1) + Night(before.sleeps + next.sleeps)
    }

    /** When several apps wrote about the same night, the one that knows the stages has it, unless it saw less than half. */
    private fun choose(nights: List<Night>): Night {
        val longest = nights.maxBy { it.asleep }
        return nights.filter { it.stages.isNotEmpty() && it.asleep * 2 >= longest.asleep }.maxByOrNull { it.asleep } ?: longest
    }

    /** [last] is the last reading, and [today] and [resting] are about today. */
    fun heart(last: Pair<Instant, Long>?, today: Pulse?, resting: Long?, hours: List<Pair<Instant, Pulse>>, zone: ZoneId): JsonObject? {
        fun JsonObjectBuilder.put(pulse: Pulse) {
            put("low", pulse.low)
            put("high", pulse.high)
            put("average", pulse.average)
        }
        if (last == null) return null
        return buildJsonObject {
            put("value", last.second)
            put("time", iso(last.first, zone))
            today?.let { put(it) }
            resting?.let { put("resting", it) }
            putJsonArray("hours") {
                hours.sortedBy { it.first }.forEach { (time, pulse) ->
                    add(buildJsonObject {
                        put("time", iso(time, zone))
                        put(pulse)
                    })
                }
            }
        }
    }

    /** The last one first. Of several that are about the same time only the longest stays, because more than one app may have written it. */
    fun distinct(workouts: List<Workout>): List<Workout> = workouts
        .sortedByDescending { it.length }
        .fold(emptyList<Workout>()) { kept, next ->
            fun shared(other: Workout) = seconds(maxOf(next.start, other.start), minOf(next.end, other.end))
            if (next.length < 60 || kept.any { shared(it) * 2 > next.length }) kept else kept + next
        }
        .sortedByDescending { it.start }

    /** [workouts] as they come out of [distinct]. */
    fun workouts(workouts: List<Workout>, now: ZonedDateTime): JsonObject? {
        if (workouts.isEmpty()) return null
        val today = now.toLocalDate()
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        fun start(day: LocalDate) = day.atStartOfDay(now.zone).toInstant()
        fun minutes(from: LocalDate, until: LocalDate) =
            minutes(covered(workouts.map { maxOf(it.start, start(from)) to minOf(it.end, start(until)) }))
        return buildJsonObject {
            put("value", minutes(monday, today.plusDays(1)))
            put("count", workouts.count { it.start >= start(monday) })
            putJsonArray("history") { days(today).forEach { add(minutes(it, it.plusDays(1))) } }
            putJsonArray("items") {
                workouts.take(MAX_WORKOUTS).forEach {
                    add(buildJsonObject {
                        put("title", it.title)
                        put("icon", it.icon)
                        put("start", iso(it.start, now.zone))
                        put("end", iso(it.end, now.zone))
                        put("minutes", minutes(it.length))
                        it.distance?.let { km -> put("distance", (km * 100).roundToLong() / 100.0) }
                        it.calories?.let { calories -> put("calories", calories.roundToLong()) }
                    })
                }
            }
        }
    }

    private val Workout.length get() = seconds(start, end)

    /** The last [DAYS] days up to [last], which comes at the end. */
    private fun days(last: LocalDate) = (DAYS - 1L downTo 0).map(last::minusDays)

    /** How many seconds are in at least one of [times]. */
    private fun covered(times: List<Pair<Instant, Instant>>): Long {
        var until = Instant.MIN
        return times.sortedBy { it.first }.sumOf { (start, end) ->
            val from = maxOf(start, until)
            until = maxOf(until, end)
            if (from < end) seconds(from, end) else 0
        }
    }

    private fun seconds(from: Instant, to: Instant) = Duration.between(from, to).seconds

    private fun minutes(seconds: Long) = (seconds / 60.0).roundToLong()

    /** Whole minutes, and a hair more than that, so that a drawing that cuts the hours into hours and minutes does not lose one. */
    private fun hours(seconds: Long) = ceil(minutes(seconds) / 60.0 * 10_000) / 10_000

    private fun iso(time: Instant, zone: ZoneId) = time.truncatedTo(ChronoUnit.SECONDS).atZone(zone).toOffsetDateTime().toIso()
}
