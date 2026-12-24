package dev.tessera.app.widget

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.Text
import dev.tessera.app.R
import dev.tessera.core.RenderedButton
import dev.tessera.core.RenderedCard
import dev.tessera.core.RenderedChart
import dev.tessera.core.TapAction
import dev.tessera.core.Trend
import java.text.NumberFormat
import kotlin.math.roundToInt

/** What a metric card has room for. The value matters most, so the rest gives way to it as the widget gets smaller. */
internal class MetricPlan(private val card: RenderedCard.Metric, private val style: Style, private val room: DpSize) {
    val width = room.width
    val label = (style.line(12.sp) + 3.dp).let { if (room.height >= it * 2) it else 0.dp }
    private var spare = room.height - label - MIN_VALUE
    private val buttonsBeside = if (spare < BUTTONS) planButtons(room.width - BESIDE_BUTTONS - minValueWidth(), stretch = false) else emptyList()

    /** One launcher row has room next to the value but not under it. */
    val isRow = room.height < 76.dp || buttonsBeside.isNotEmpty()

    // The order matters: what comes first is the last to go.
    val buttons = if (isRow) buttonsBeside else planButtons(room.width, stretch = true).takeIf { it.isNotEmpty() && take(BUTTONS) > 0.dp }.orEmpty()
    val footer = if (card.delta != null || card.caption != null) take(style.line(13.sp) + 4.dp) else 0.dp
    val progress = if (card.progress != null) take(PROGRESS) else 0.dp

    /** The height for the value, and for a chart above it. */
    private val space = room.height - label - footer - progress - if (isRow || buttons.isEmpty()) 0.dp else BUTTONS
    val isChartBeside = room.width >= 200.dp && room.height < 170.dp
    val chart: DpSize? = when {
        card.chart == null || (isRow && buttons.isNotEmpty()) -> null
        isChartBeside -> chartBeside()
        isRow -> null
        else -> chartAbove()
    }

    private val textWidth = room.width - when {
        chart != null && isChartBeside -> chart.width + BESIDE_CHART
        isRow && buttons.isNotEmpty() -> buttons.width + BESIDE_BUTTONS
        else -> 0.dp
    }
    val valueSize = valueSize(textWidth, if (chart != null && !isChartBeside) space - chart.height - AROUND_CHART else space)

    /** Left out when there would be only a few letters of it next to the delta. */
    val caption: String? = card.caption?.takeIf { caption ->
        val left = textWidth - (card.delta?.let { style.width(it, 13.sp) + 8.dp } ?: 0.dp)
        left >= style.width(caption, 13.sp).coerceAtMost(56.dp)
    }

    /** A lone button that does not fit gives its action to the card, unless the card has something of its own to do. */
    val tap: TapAction =
        if (buttons.isEmpty() && card.buttons.size == 1 && card.tap == TapAction.Refresh) card.buttons.single().tap else card.tap

    private fun take(height: Dp): Dp {
        if (isRow || spare < height) return 0.dp
        spare -= height
        return height
    }

    private fun valueSize(width: Dp, height: Dp) = style.fit(card.value, width, height, MAX_VALUE)

    private fun minValueWidth(): Dp =
        style.width(card.value, style.fit(card.value, room.width, room.height - label, max = 24f)).coerceAtLeast(36.dp)

    private fun chartBeside(): DpSize? {
        val alone = valueSize(room.width, space)
        val width = (room.width - style.width(card.value, alone) - BESIDE_CHART).coerceIn(MIN_CHART_WIDTH, room.width * 0.45f)
        val beside = valueSize(room.width - width - BESIDE_CHART, space)
        if (beside < alone && beside.value < SMALL_VALUE) return null
        val height = if (isRow) room.height.coerceAtMost(48.dp) else (space + footer).coerceAtMost(72.dp)
        return DpSize(width, height)
    }

    /** Takes what a value of the full size leaves, or else what a smaller value leaves. */
    private fun chartAbove(): DpSize? = listOf(MAX_VALUE, SMALL_VALUE + 8)
        .map { max -> space - AROUND_CHART - style.line(style.fit(card.value, room.width, space, max)) }
        .firstOrNull { it >= MIN_CHART_HEIGHT }
        ?.let { DpSize(room.width, it.coerceAtMost(104.dp)) }

    /**
     * As many of the first buttons as this width allows, but not one out of several: a lone "−1" is worse than nothing.
     * Labels that are too long are shortened.
     */
    private fun planButtons(width: Dp, stretch: Boolean): List<PlannedButton> {
        val wanted = card.buttons.map { (style.width(it.label, style.buttonSize) + BUTTON_PADDING * 2).coerceAtLeast(MIN_BUTTON_WIDTH) }
        val count = wanted.indices.map { it + 1 }.lastOrNull { n ->
            wanted.take(n).fold(BETWEEN_BUTTONS * (n - 1)) { sum, it -> sum + it.coerceAtMost(SHORTENED_BUTTON_WIDTH) } <= width
        } ?: 0
        if (count == 0 || (count == 1 && wanted.size > 1)) return emptyList()

        val share = (width - BETWEEN_BUTTONS * (count - 1)) / count
        val widest = wanted.take(count).max()
        val widths = when {
            !stretch || widest > share -> shareOut(wanted.take(count), width - BETWEEN_BUTTONS * (count - 1))
            // From edge to edge on a narrow card. On a wide one that would make the buttons louder than the value.
            room.width < 200.dp -> List(count) { share }
            else -> List(count) { share.coerceAtMost(widest + 24.dp) }
        }
        return card.buttons.zip(widths, ::PlannedButton)
    }

    /** The narrow ones get all they want, and the wide ones divide what is left. */
    private fun shareOut(wanted: List<Dp>, width: Dp): List<Dp> {
        val result = wanted.toMutableList()
        var left = width
        wanted.indices.sortedBy { wanted[it] }.forEachIndexed { done, index ->
            result[index] = wanted[index].coerceAtMost(left / (wanted.size - done))
            left -= result[index]
        }
        return result
    }

    private companion object {
        /** Large enough to still be the first thing you see. */
        val MIN_VALUE = 34.dp
        const val MAX_VALUE = 46f
        const val SMALL_VALUE = 26f
        val PROGRESS = 14.dp
        val MIN_CHART_WIDTH = 96.dp
        val MIN_CHART_HEIGHT = 28.dp
        val AROUND_CHART = 12.dp
        val MIN_BUTTON_WIDTH = 44.dp

        /** Enough for the start of a label. */
        val SHORTENED_BUTTON_WIDTH = 56.dp
    }
}

internal data class PlannedButton(val button: RenderedButton, val width: Dp)

private val List<PlannedButton>.width: Dp
    get() = fold(-BETWEEN_BUTTONS) { sum, it -> sum + it.width + BETWEEN_BUTTONS }

@Composable
internal fun Metric(card: RenderedCard.Metric, plan: MetricPlan, style: Style) {
    val colors = style.colors
    val chart = card.chart
    Column(GlanceModifier.fillMaxSize()) {
        Row(
            GlanceModifier.fillMaxWidth().defaultWeight(),
            verticalAlignment = if (plan.isRow) Alignment.CenterVertically else Alignment.Bottom,
        ) {
            Column(GlanceModifier.defaultWeight().fillMaxHeight()) {
                if (plan.label > 0.dp) Text(card.label, style = style.strong(colors.accent, 12.sp), maxLines = 1)
                Box(GlanceModifier.fillMaxWidth().defaultWeight(), contentAlignment = Alignment.Center) {
                    if (chart != null && plan.chart != null && !plan.isChartBeside) Chart(chart, plan.chart, style)
                }
                Text(style.oneWay(card.value), style = style.strong(colors.value, plan.valueSize), maxLines = 1)
                if (plan.footer > 0.dp) Footer(card, plan.caption, style)
                // A value on its own belongs in the middle.
                if (plan.label == 0.dp) Spacer(GlanceModifier.defaultWeight())
            }
            if (chart != null && plan.chart != null && plan.isChartBeside) {
                Spacer(GlanceModifier.width(BESIDE_CHART))
                Chart(chart, plan.chart, style)
            }
            if (plan.isRow && plan.buttons.isNotEmpty()) {
                Spacer(GlanceModifier.width(BESIDE_BUTTONS))
                Buttons(plan.buttons, style, top = 0.dp, height = 40.dp, R.drawable.pill_ripple)
            }
        }
        val progress = card.progress
        if (plan.progress > 0.dp && progress != null) {
            Spacer(GlanceModifier.height(plan.progress - PROGRESS_BAR))
            ProgressBar(progress, plan.width, style)
        }
        if (!plan.isRow && plan.buttons.isNotEmpty()) {
            Buttons(plan.buttons, style, top = 8.dp, height = BUTTONS, R.drawable.button_ripple)
        }
    }
}

@Composable
private fun Footer(card: RenderedCard.Metric, caption: String?, style: Style) {
    val colors = style.colors
    Row(GlanceModifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        card.delta?.let { delta ->
            val color = when (card.trend) {
                Trend.UP -> colors.up
                Trend.DOWN -> colors.down
                Trend.FLAT -> colors.muted
            }
            Text(style.oneWay(delta), style = style.strong(color, 13.sp), maxLines = 1)
            if (caption != null) Spacer(GlanceModifier.width(8.dp))
        }
        caption?.let { Text(it, style = style.plain(colors.muted, 13.sp), maxLines = 1) }
    }
}

/** Glance has one of its own, but that is always purple before Android 12. */
@Composable
private fun ProgressBar(progress: Float, width: Dp, style: Style) {
    val percent = NumberFormat.getPercentInstance(style.locale).format(progress)
    Box(
        GlanceModifier.fillMaxWidth().height(PROGRESS_BAR).pill(style.colors.track).semantics { contentDescription = percent },
        contentAlignment = Alignment.CenterStart,
    ) {
        if (progress > 0f) {
            val done = if (progress < 1f) GlanceModifier.width((width * progress).coerceAtLeast(PROGRESS_BAR)) else GlanceModifier.fillMaxWidth()
            Box(done.height(PROGRESS_BAR).pill(style.colors.accent)) {}
        }
    }
}

@Composable
private fun Chart(chart: RenderedChart, size: DpSize, style: Style) {
    val context = LocalContext.current
    val bitmap = remember(chart, size, style.density) {
        chartBitmap(chart, (size.width.value * style.density).roundToInt(), (size.height.value * style.density).roundToInt(), style.density)
    }
    val number = NumberFormat.getInstance(style.locale)
    Image(
        provider = ImageProvider(bitmap),
        contentDescription = context.getString(
            R.string.widget_chart, number.format(chart.points.min()), number.format(chart.points.max()), number.format(chart.points.last()),
        ),
        modifier = GlanceModifier.size(size.width, size.height),
        contentScale = ContentScale.FillBounds,
        colorFilter = ColorFilter.tint(style.colors.accent),
    )
}

/** Each button is a little pill in a taller area that reacts to a tap. */
@Composable
private fun Buttons(buttons: List<PlannedButton>, style: Style, top: Dp, height: Dp, @DrawableRes ripple: Int) {
    Row {
        buttons.forEachIndexed { index, (button, width) ->
            if (index > 0) Spacer(GlanceModifier.width(BETWEEN_BUTTONS))
            Box(GlanceModifier.size(width, height).tap(button.tap, style, ripple).padding(top = top)) {
                Box(GlanceModifier.fillMaxSize().pill(style.colors.button), contentAlignment = Alignment.Center) {
                    Text(
                        style.oneWay(style.shorten(button.label, style.buttonSize, width - BUTTON_PADDING * 2)),
                        // Read out in full, also when there is no room to write it in full.
                        GlanceModifier.semantics { contentDescription = button.label },
                        style = style.strong(if (button.tap == TapAction.None) style.colors.muted else style.colors.text, style.buttonSize),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** The pills are 32 dp high. The 8 dp above them belong to the area that reacts. */
private val BUTTONS = 40.dp
private val PROGRESS_BAR = 6.dp
private val BUTTON_PADDING = 10.dp
private val BETWEEN_BUTTONS = 8.dp
private val BESIDE_BUTTONS = 12.dp
private val BESIDE_CHART = 20.dp
