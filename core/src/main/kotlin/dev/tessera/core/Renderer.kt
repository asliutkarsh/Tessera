package dev.tessera.core

import kotlinx.serialization.json.JsonArray
import java.math.BigDecimal

/** A template with every binding resolved: only text, numbers and links are left for the UI to draw. */
data class RenderedWidget(val name: String, val theme: Theme, val cards: List<RenderedCard>)

sealed interface RenderedCard {
    val tap: TapAction

    data class Metric(
        val label: String,
        val value: String,
        val delta: String?,
        val trend: Trend,
        val caption: String?,
        /** 0 to 1. */
        val progress: Float?,
        override val tap: TapAction,
    ) : RenderedCard

    data class Rows(
        val title: String,
        val rows: List<Row>,
        val empty: String,
        override val tap: TapAction,
    ) : RenderedCard {
        data class Row(val title: String, val subtitle: String?, val trailing: String?, val tap: TapAction?)
    }

    data class Photo(val image: String?, val title: String?, val text: String?, override val tap: TapAction) : RenderedCard

    data class Text(val text: String, val title: String?, override val tap: TapAction) : RenderedCard
}

enum class Trend { UP, DOWN, FLAT }

sealed interface TapAction {
    data object Refresh : TapAction
    data object None : TapAction
    data class OpenUrl(val url: String) : TapAction
}

object Renderer {
    /**
     * [template] must have passed [TemplateParser.parse]. Sources missing from [data] render as dashes,
     * or as their sample when [useSamples] is set.
     */
    fun render(
        template: WidgetTemplate,
        data: Map<String, SourceSnapshot>,
        format: FormatContext,
        useSamples: Boolean = false,
    ): RenderedWidget {
        val snapshots = template.sources.mapNotNull { (name, source) ->
            val fallback = when (source) {
                is StaticSource -> source.data
                is RestSource -> source.sample.takeIf { useSamples }
                DeviceSource -> null
            }
            val snapshot = data[name] ?: fallback?.let { SourceSnapshot(it, format.now) }
            snapshot?.let { name to it }
        }.toMap()
        val scope = Scope(snapshots, template.sources.keys.singleOrNull())
        return RenderedWidget(template.name, template.theme, template.cards.map { card(it, scope, format) })
    }

    private fun card(card: Card, scope: Scope, format: FormatContext): RenderedCard {
        fun text(value: String) = BoundText.parse(value).render(scope, format)
        fun optional(value: String?) = value?.let { BoundText.parse(it).renderOrNull(scope, format) }?.ifBlank { null }
        val tap = tap(card.tap, scope, format)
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
                )
            }
            is ListCard -> RenderedCard.Rows(
                title = text(card.title),
                rows = rows(card, scope, format),
                empty = text(card.empty),
                tap = tap,
            )
            is PhotoCard -> RenderedCard.Photo(
                image = optional(card.image)?.takeIf { it.startsWith("https://") || it.startsWith(LOCAL_IMAGE_PREFIX) },
                title = optional(card.title),
                text = optional(card.text),
                tap = tap,
            )
            is TextCard -> RenderedCard.Text(text(card.text), optional(card.title), tap)
        }
    }

    private fun rows(card: ListCard, scope: Scope, format: FormatContext): List<RenderedCard.Rows.Row> {
        val selected = Expression.parse(card.items).evaluate(scope, format)
        // `$todos` and `$todos[*]` should both do what the author means.
        val items = if (selected.size == 1 && selected[0] is JsonArray) selected[0] as JsonArray else selected
        return items.take(card.limit).map { item ->
            val row = Scope(scope.sources, scope.soleSource, item)
            fun optional(value: String?) = value?.let { BoundText.parse(it).renderOrNull(row, format) }?.ifBlank { null }
            RenderedCard.Rows.Row(
                title = BoundText.parse(card.row.title).render(row, format),
                subtitle = optional(card.row.subtitle),
                trailing = optional(card.row.trailing),
                tap = card.row.tap?.let { tap(it, row, format) },
            )
        }
    }

    /** Links can come from an API response, so what they resolve to is checked again here. */
    private fun tap(value: String, scope: Scope, format: FormatContext): TapAction {
        val target = BoundText.parse(value).renderOrNull(scope, format)
        return when {
            target == TAP_REFRESH -> TapAction.Refresh
            target != null && target.startsWith("https://") -> TapAction.OpenUrl(target)
            else -> TapAction.None
        }
    }

    private fun trend(delta: String?): Trend = when (delta?.trimStart()?.firstOrNull()) {
        '+', '▲' -> Trend.UP
        '-', '−', '▼' -> Trend.DOWN
        else -> Trend.FLAT
    }

    private fun fraction(value: String?, max: String?): Float? {
        val part = value?.trim()?.toBigDecimalOrNull() ?: return null
        val whole = max?.trim()?.toBigDecimalOrNull() ?: return null
        if (whole <= BigDecimal.ZERO) return null
        return (part.toFloat() / whole.toFloat()).coerceIn(0f, 1f)
    }
}
