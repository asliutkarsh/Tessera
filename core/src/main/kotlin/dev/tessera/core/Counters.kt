package dev.tessera.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

object Counters {
    private const val MAX_HISTORY = 30

    /** Beyond this a Double can no longer hold the decimals that [clean] keeps. */
    private const val MAX_COUNT = 1e9
    private const val DECIMALS = 6

    /** `LocalDate.EPOCH` only exists from Android 14. */
    private val WHOLE_TIME: LocalDate = LocalDate.of(1970, 1, 1)

    /** The first day of the period that [day] is in. Counts are stored under it. `NEVER` always gives the same day. */
    fun period(resets: CounterReset, day: LocalDate): LocalDate = when (resets) {
        CounterReset.DAILY -> day
        CounterReset.WEEKLY -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        CounterReset.MONTHLY -> day.withDayOfMonth(1)
        CounterReset.NEVER -> WHOLE_TIME
    }

    /** What bindings see. [entries] maps the first day of each period to its count. */
    fun data(goal: Double?, resets: CounterReset, entries: Map<LocalDate, Double>, today: LocalDate): JsonObject {
        val current = period(resets, today)
        // A counter that used to reset at another time still has its old entries, and a clock set back leaves later ones.
        val counts = entries.filterKeys { it <= current && it == period(resets, it) && (it != WHOLE_TIME || resets == CounterReset.NEVER) }
            .mapValues { clean(it.value) }
        val target = goal?.let(::clean)?.takeIf { it.signum() > 0 }
        fun count(period: LocalDate) = counts[period] ?: BigDecimal.ZERO
        fun qualifies(period: LocalDate) = if (target == null) count(period).signum() > 0 else count(period) >= target

        var best = 0
        var run = 0
        var last: LocalDate? = null
        counts.keys.filter(::qualifies).sorted().forEach { period ->
            run = if (last != null && last == before(resets, period)) run + 1 else 1
            best = maxOf(best, run)
            last = period
        }
        val isAlive = last != null && (last == current || last == before(resets, current))

        val first = counts.keys.minOrNull() ?: current
        val history = generateSequence(current) { period -> before(resets, period)?.takeIf { it >= first } }
            .take(MAX_HISTORY).map { count(it).toNode() }.toList().asReversed()

        return buildJsonObject {
            put("value", count(current).toNode())
            if (target != null) {
                put("goal", target.toNode())
                put("left", (target - count(current)).max(BigDecimal.ZERO).toNode())
            }
            put("streak", JsonPrimitive(if (isAlive) run else 0))
            put("best", JsonPrimitive(best))
            put("history", JsonArray(history))
        }
    }

    /** The other way round: counts that give this [data]. */
    fun entries(data: JsonObject, resets: CounterReset, today: LocalDate): Map<LocalDate, Double> {
        val history = (data["history"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }.asReversed()
        return generateSequence(period(resets, today)) { before(resets, it) }.zip(history.asSequence()).toMap()
    }

    /** The new count after a tap. A null [amount] starts again from zero. */
    fun apply(current: Double, amount: Double?): Double =
        if (amount == null) 0.0 else clean((clean(current) + clean(amount)).toDouble()).max(BigDecimal.ZERO).toDouble()

    private fun before(resets: CounterReset, period: LocalDate): LocalDate? = when (resets) {
        CounterReset.DAILY -> period.minusDays(1)
        CounterReset.WEEKLY -> period.minusWeeks(1)
        CounterReset.MONTHLY -> period.minusMonths(1)
        CounterReset.NEVER -> null
    }

    /** Works in decimals, so that ten taps of 0.1 make 1 and not 0.9999999999999999. */
    private fun clean(value: Double): BigDecimal {
        if (value.isNaN()) return BigDecimal.ZERO
        return BigDecimal.valueOf(value.coerceIn(-MAX_COUNT, MAX_COUNT)).setScale(DECIMALS, RoundingMode.HALF_UP)
    }

    /** Android 8 does not strip the zeros of zero itself. */
    private fun BigDecimal.toNode() = JsonPrimitive(if (signum() == 0) BigDecimal.ZERO else BigDecimal(stripTrailingZeros().toPlainString()))
}

/** What the step sensor last said. It counts from the last restart of the phone. */
data class StepReading(val sinceBoot: Long, val bootedAt: Long)

object Steps {
    /** The boot time is worked out from two clocks, so it is never exactly the same twice. */
    private const val DRIFT_MILLIS = 90_000L

    /** Steps taken between two readings. The first reading only sets the starting point. */
    fun taken(last: StepReading?, now: StepReading): Long {
        if (last == null) return 0
        // Only a later boot time is a restart. An earlier one means that the clock was set back.
        val restarted = now.sinceBoot < last.sinceBoot || now.bootedAt - last.bootedAt > DRIFT_MILLIS
        return (if (restarted) now.sinceBoot else now.sinceBoot - last.sinceBoot).coerceAtLeast(0)
    }
}
