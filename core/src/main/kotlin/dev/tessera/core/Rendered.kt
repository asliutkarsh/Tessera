package dev.tessera.core

import java.util.Locale

/** A template with every binding resolved: only text, numbers and links are left for the UI to draw. */
data class RenderedWidget(val name: String, val theme: Theme, val cards: List<RenderedCard>)

sealed interface RenderedCard {
    val tap: TapAction
    val colors: RenderedColors

    data class Metric(
        val label: String,
        val value: String,
        val delta: String?,
        val trend: Trend,
        val caption: String?,
        /** 0 to 1. */
        val progress: Float?,
        override val tap: TapAction,
        val chart: RenderedChart? = null,
        val buttons: List<RenderedButton> = emptyList(),
        override val colors: RenderedColors = RenderedColors(),
    ) : RenderedCard

    data class Rows(
        val title: String,
        val rows: List<Row>,
        val empty: String,
        override val tap: TapAction,
        override val colors: RenderedColors = RenderedColors(),
    ) : RenderedCard {
        data class Row(
            val title: String,
            val subtitle: String?,
            val trailing: String?,
            val tap: TapAction?,
            val color: WidgetColor? = null,
        )
    }

    data class Photo(
        val image: String?,
        val title: String?,
        val text: String?,
        override val tap: TapAction,
        override val colors: RenderedColors = RenderedColors(),
    ) : RenderedCard

    data class Text(
        val text: String,
        val title: String?,
        override val tap: TapAction,
        override val colors: RenderedColors = RenderedColors(),
    ) : RenderedCard
}

/** Null means the theme's own colour. */
data class RenderedColors(
    val value: WidgetColor? = null,
    val accent: WidgetColor? = null,
    val background: WidgetColor? = null,
)

sealed interface WidgetColor {
    /** `0xRRGGBB`. */
    data class Rgb(val rgb: Int) : WidgetColor

    /** Written in lower case in a template. The UI picks a shade that suits the theme. */
    enum class Named : WidgetColor { RED, ORANGE, YELLOW, GREEN, BLUE, PURPLE, GRAY }

    companion object {
        private val HEX = Regex("#[0-9A-Fa-f]{6}")
        private val NAMES = Named.entries.associateBy { it.name.lowercase(Locale.ROOT) }

        /** Null when [text] is not a colour. */
        internal fun parse(text: String): WidgetColor? = text.trim().let {
            NAMES[it] ?: if (it.matches(HEX)) Rgb(it.drop(1).toInt(16)) else null
        }

        internal val names: Set<String> get() = NAMES.keys
    }
}

/** At least two points, oldest first, and few enough to draw. */
data class RenderedChart(val points: List<Double>, val kind: ChartKind)

data class RenderedButton(val label: String, val tap: TapAction)

enum class Trend { UP, DOWN, FLAT }

sealed interface TapAction {
    data object Refresh : TapAction
    data object None : TapAction
    data class OpenUrl(val url: String) : TapAction

    /** Adds [amount] to a counter, or sets it back to zero when [amount] is null. */
    data class Count(val counterId: String, val resets: CounterReset, val amount: Double?) : TapAction
}
