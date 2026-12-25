package dev.tessera.core

/** Decides what a background run should do, so that the worker itself has nothing to work out. */
object RefreshPlanner {
    /** WorkManager may run a little early. Without slack, a source would then wait a whole extra period. */
    private const val SLACK_MILLIS = 2 * 60_000L

    /** How often to wake for these sources, or null when none of them can change by itself. */
    fun periodMinutes(sources: Collection<Source>): Long? = sources.mapNotNull { source ->
        when (source) {
            is NetworkSource -> source.refreshMinutes
            is CounterSource, is OwnSource -> null
            is StepsSource, is CalendarSource, is HealthSource, DeviceSource, MusicSource -> MIN_REFRESH_MINUTES
        }
    }.minOrNull()?.coerceAtLeast(MIN_REFRESH_MINUTES)?.toLong()

    /** [last] is the time of the last attempt. A clock that moved backwards counts as due. */
    fun isDue(intervalMinutes: Int, last: Long?, now: Long): Boolean =
        last == null || now < last || now - last >= intervalMinutes.coerceAtLeast(MIN_REFRESH_MINUTES) * 60_000L - SLACK_MILLIS
}
