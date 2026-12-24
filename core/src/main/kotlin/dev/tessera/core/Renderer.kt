package dev.tessera.core

import java.math.BigDecimal
import kotlin.math.abs
import kotlin.math.sin

object Renderer {
    /**
     * [template] must have passed [TemplateParser.parse]. Sources missing from [data] render as dashes,
     * or as their sample when [useSamples] is set. [failed] holds the sources whose last fetch did not work,
     * and [history] the recorded points of each [Track], by its key.
     */
    fun render(
        template: WidgetTemplate,
        data: Map<String, SourceSnapshot>,
        format: FormatContext,
        useSamples: Boolean = false,
        failed: Set<String> = emptySet(),
        history: Map<String, List<Sample>> = emptyMap(),
    ): RenderedWidget {
        val cards = CardRenderer(template, template.scope(data, format, failed, useSamples), format, useSamples, history)
        return RenderedWidget(template.name, template.theme, template.cards.map(cards::render))
    }
}

/** What the expressions of a template can read, given what was fetched. */
internal fun WidgetTemplate.scope(
    data: Map<String, SourceSnapshot>,
    format: FormatContext,
    failed: Set<String> = emptySet(),
    useSamples: Boolean = false,
): Scope {
    val snapshots = sources.mapNotNull { (name, source) ->
        val snapshot = data[name]
            ?: source.takeIf { useSamples || it is StaticSource }?.sampleData?.let { SourceSnapshot(it, format.now) }
        snapshot?.let { name to it }
    }.toMap()
    return Scope(snapshots, sources.keys.singleOrNull(), failed = failed)
}

/** `add:water`, `add:water:2.5` or `reset:water`. Only valid when the source is a counter. */
internal class CountTap private constructor(val source: String, /** Null for a reset. */ val amount: String?) {
    /** Null when it is not a number that would change the count. */
    val number: Double? get() = amount?.toNumber()?.takeIf { it.signum() != 0 }?.toDouble()

    companion object {
        fun parse(tap: String): CountTap? = when {
            tap.startsWith(TAP_RESET_PREFIX) -> CountTap(tap.removePrefix(TAP_RESET_PREFIX), null)
            tap.startsWith(TAP_ADD_PREFIX) -> tap.removePrefix(TAP_ADD_PREFIX).let {
                CountTap(it.substringBefore(':'), it.substringAfter(':', "1"))
            }
            else -> null
        }
    }
}

private const val MAX_POINTS = 60
private const val SAMPLE_POINTS = 24

private class CardRenderer(
    private val template: WidgetTemplate,
    private val scope: Scope,
    private val format: FormatContext,
    private val useSamples: Boolean,
    private val history: Map<String, List<Sample>>,
) {
    fun render(card: Card): RenderedCard {
        val tap = tap(card.tap)
        val colors = RenderedColors(
            value = color(card.colors?.value),
            accent = color(card.colors?.accent),
            background = color(card.colors?.background),
        )
        return when (card) {
            is MetricCard -> {
                val delta = optional(card.delta)
                RenderedCard.Metric(
                    label = text(card.label),
                    value = text(card.value),
                    delta = delta,
                    trend = trend(delta),
                    caption = optional(card.caption),
                    progress = card.progress?.let { fraction(optional(it.value), optional(it.max)) },
                    tap = tap,
                    chart = card.chart?.let(::chart),
                    buttons = card.buttons.map { RenderedButton(text(it.label), tap(it.tap)) },
                    colors = colors,
                )
            }
            is ListCard -> RenderedCard.Rows(text(card.title), rows(card), text(card.empty), tap, colors)
            is PhotoCard -> RenderedCard.Photo(
                image = optional(card.image)?.takeIf { it.startsWith("https://") || it.startsWith(LOCAL_IMAGE_PREFIX) },
                title = optional(card.title),
                text = optional(card.text),
                tap = tap,
                colors = colors,
            )
            is TextCard -> RenderedCard.Text(text(card.text), optional(card.title), tap, colors)
        }
    }

    private fun text(value: String, scope: Scope = this.scope) = BoundText.parse(value).render(scope, format)

    private fun optional(value: String?, scope: Scope = this.scope) =
        value?.let { BoundText.parse(it).renderOrNull(scope, format) }?.ifBlank { null }

    private fun color(value: String?, scope: Scope = this.scope) = optional(value, scope)?.let(WidgetColor::parse)

    private fun rows(card: ListCard): List<RenderedCard.Rows.Row> =
        Expression.parse(card.items).evaluate(scope, format).items().take(card.limit).map { item ->
            val row = Scope(scope.sources, scope.soleSource, item, scope.failed)
            RenderedCard.Rows.Row(
                title = text(card.row.title, row),
                subtitle = optional(card.row.subtitle, row),
                trailing = optional(card.row.trailing, row),
                tap = card.row.tap?.let { tap(it, row) },
                color = color(card.row.color, row),
            )
        }

    /**
     * Links can come from an API response, so what they resolve to is checked again here.
     * Counting is only ever up to the template, never to a response.
     */
    private fun tap(value: String, scope: Scope = this.scope): TapAction {
        CountTap.parse(value)?.let { tap ->
            val counter = template.sources.getValue(tap.source) as CounterSource
            return TapAction.Count(counter.id, counter.resets, tap.number)
        }
        val target = BoundText.parse(value).renderOrNull(scope, format)
        return when {
            target == TAP_REFRESH -> TapAction.Refresh
            target != null && target.startsWith("https://") -> TapAction.OpenUrl(target)
            else -> TapAction.None
        }
    }

    private fun chart(chart: Chart): RenderedChart? {
        val points = if (chart.values != null) {
            Expression.parse(chart.values).evaluate(scope, format).items().mapNotNull { it.toNumber()?.toDouble() }
        } else {
            tracked(chart)
        }
        return if (points.size < 2) null else RenderedChart(thin(points), chart.kind)
    }

    private fun tracked(chart: Chart): List<Double> {
        val track = template.track(chart) ?: return emptyList()
        val oldest = format.now - track.days * 24 * 60 * 60_000L
        val recorded = history[track.key].orEmpty().filter { it.at >= oldest }.sortedBy { it.at }.map { it.value }
        if (recorded.size >= 2 || !useSamples) return recorded
        return track.value(scope, format)?.let(::madeUpLine).orEmpty()
    }

    /** Shows in a preview what a chart will look like once there is something to draw. */
    private fun madeUpLine(end: Double): List<Double> {
        val size = if (end == 0.0) 1.0 else abs(end)
        return (SAMPLE_POINTS - 1 downTo 0).map { left ->
            end - size * (0.04 * left / SAMPLE_POINTS + 0.012 * sin(left * 0.8))
        }
    }

    /** The last point is the one people compare with the number above it, so it stays as it is. */
    private fun thin(points: List<Double>): List<Double> {
        if (points.size <= MAX_POINTS) return points
        val earlier = points.dropLast(1)
        val buckets = MAX_POINTS - 1
        return List(buckets) { earlier.subList(it * earlier.size / buckets, (it + 1) * earlier.size / buckets).average() } + points.last()
    }

    private fun trend(delta: String?): Trend = when (delta?.trimStart()?.firstOrNull()) {
        '+', '▲' -> Trend.UP
        '-', '−', '▼' -> Trend.DOWN
        else -> Trend.FLAT
    }

    private fun fraction(value: String?, max: String?): Float? {
        val part = value?.toNumber() ?: return null
        val whole = max?.toNumber() ?: return null
        if (whole <= BigDecimal.ZERO) return null
        return (part.toDouble() / whole.toDouble()).toFloat().coerceIn(0f, 1f)
    }
}
