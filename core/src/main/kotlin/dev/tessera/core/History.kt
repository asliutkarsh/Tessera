package dev.tessera.core

/** A number written down at [at], in epoch milliseconds. */
data class Sample(val at: Long, val value: Double)

/** A `chart.track` whose values have to be recorded. The [key] stays the same while the template is edited elsewhere. */
data class Track(val key: String, val expression: String, val days: Int)

/** One for each line to record. Charts of the same value share it, and the one that goes back furthest sets the days. */
val WidgetTemplate.tracks: List<Track>
    get() = cards.mapNotNull { card -> (card as? MetricCard)?.chart?.let(::track) }
        .sortedByDescending { it.days }
        .distinctBy { it.key }

/** The current value of [track], or null when there is nothing to record. */
fun Renderer.trackedValue(
    template: WidgetTemplate,
    track: Track,
    data: Map<String, SourceSnapshot>,
    format: FormatContext,
): Double? = track.value(template.scope(data, format), format)

internal fun Track.value(scope: Scope, format: FormatContext): Double? =
    Expression.parse(expression).evaluate(scope, format).items().singleOrNull()?.toNumber()?.toDouble()

/** Null when [chart] is not tracked. */
internal fun WidgetTemplate.track(chart: Chart): Track? {
    val expression = chart.track?.trim() ?: return null
    // Widgets with the same expression over the same sources record the same numbers, so they share one line.
    val identity = Expression.parse(expression).roots.filterIsInstance<Expression.SourceRoot>()
        .map { "${it.name} ${sources.getValue(it.name ?: sources.keys.single()).identity}" }
        .distinct().joinToString("\n")
    return Track(sha256("$expression\n$identity"), expression, chart.days)
}

/** What makes two sources the same one, whatever they are called and however often they refresh. */
private val Source.identity: String
    get() = when (this) {
        is NetworkSource -> cacheKey
        is CounterSource -> "counter $id"
        is StaticSource -> data.toString()
        is CalendarSource -> "calendar $days"
        is StepsSource -> "steps"
        DeviceSource -> "device"
    }
