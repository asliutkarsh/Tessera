package dev.tessera.app.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.tessera.app.R
import dev.tessera.app.data.WidgetState
import dev.tessera.core.FontChoice
import dev.tessera.core.RenderedCard
import dev.tessera.core.TapAction
import dev.tessera.core.Theme
import dev.tessera.core.Trend
import dev.tessera.core.WeightChoice

/** What the cards need to know about the widget they are in. */
private class Style(context: Context, theme: Theme, val interactive: Boolean) {
    val colors = Palette.of(context, theme)
    private val fontScale = context.resources.configuration.fontScale
    private val family = when (theme.font) {
        FontChoice.SANS -> FontFamily.SansSerif
        FontChoice.MONO -> FontFamily.Monospace
        FontChoice.SERIF -> FontFamily.Serif
    }
    private val weight = when (theme.weight) {
        WeightChoice.NORMAL -> FontWeight.Normal
        WeightChoice.MEDIUM -> FontWeight.Medium
        WeightChoice.BOLD -> FontWeight.Bold
    }
    private val characterWidth = if (theme.font == FontChoice.MONO) 0.61f else 0.56f

    fun strong(color: ColorProvider, size: TextUnit) = TextStyle(color, size, weight, fontFamily = family)
    fun plain(color: ColorProvider, size: TextUnit) = TextStyle(color, size, fontFamily = family)

    /** RemoteViews cannot measure text, so the largest size that fits on a line is estimated. */
    fun fit(text: String, width: Dp, height: Dp, max: Float): TextUnit {
        val byWidth = width.value / (text.length.coerceAtLeast(1) * characterWidth)
        val byHeight = height.value / LINE_HEIGHT
        return (minOf(byWidth, byHeight) / fontScale).coerceIn(14f, max).sp
    }
}

/**
 * Draws a widget. The in-app preview runs this same function through the same RemoteViews
 * translation, so the two cannot drift apart. It passes `interactive = false`.
 */
@Composable
fun WidgetContent(state: WidgetState, interactive: Boolean = true) {
    val theme = state.widget.theme
    val style = Style(LocalContext.current, theme, interactive)
    val size = LocalSize.current
    val card = state.card
    val isDeck = state.widget.cards.size > 1
    // One launcher row has no space for a page bar, so there a tap turns the page instead.
    val isCompact = size.height < 100.dp
    val hasBar = isDeck && !isCompact
    val bar = if (hasBar) DECK_BAR else 0.dp
    val padding = if (isCompact) theme.padding.dp.coerceAtMost(8.dp) else theme.padding.dp

    Box(
        modifier = GlanceModifier.fillMaxSize()
            .appWidgetBackground()
            .rounded(style.colors.background, theme.radius)
            .let { if (isDeck && isCompact) it.turnPage(1, style) else it.tap(card.tap, style) },
        contentAlignment = Alignment.TopEnd,
    ) {
        if (card is RenderedCard.Photo) {
            Photo(card, state, style, size, padding, bar)
        } else {
            Box(GlanceModifier.fillMaxSize().padding(padding).padding(bottom = bar)) {
                val room = DpSize(size.width - padding * 2, size.height - padding * 2 - bar)
                when (card) {
                    is RenderedCard.Metric -> Metric(card, style, room)
                    is RenderedCard.Rows -> Rows(card, style, room)
                    is RenderedCard.Text -> Quote(card, style, room)
                    is RenderedCard.Photo -> Unit
                }
            }
        }
        if (hasBar) {
            Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                DeckBar(state, style, onPhoto = card is RenderedCard.Photo && state.photo != null)
            }
        }
        if (state.errors.isNotEmpty()) {
            Box(GlanceModifier.padding(12.dp)) {
                Image(
                    provider = ImageProvider(R.drawable.dot),
                    contentDescription = LocalContext.current.getString(R.string.widget_failed),
                    modifier = GlanceModifier.size(6.dp),
                    colorFilter = ColorFilter.tint(style.colors.warning),
                )
            }
        }
    }
}

@Composable
private fun Metric(card: RenderedCard.Metric, style: Style, room: DpSize) {
    val colors = style.colors
    // The value matters most, so the rest gives way to it as the widget gets shorter.
    val tall = room.height >= 76.dp
    val label = if (room.height >= 38.dp) 19.dp else 0.dp
    val footer = if (tall && (card.delta != null || card.caption != null)) 21.dp else 0.dp
    val bar = if (tall && card.progress != null) 16.dp else 0.dp
    Column(GlanceModifier.fillMaxSize()) {
        if (label > 0.dp) Text(card.label, style = style.strong(colors.accent, 12.sp), maxLines = 1)
        Spacer(GlanceModifier.defaultWeight())
        Text(
            card.value,
            style = style.strong(colors.text, style.fit(card.value, room.width, room.height - label - footer - bar, max = 46f)),
            maxLines = 1,
        )
        if (footer > 0.dp) {
            Row(GlanceModifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                card.delta?.let { delta ->
                    val color = when (card.trend) {
                        Trend.UP -> colors.up
                        Trend.DOWN -> colors.down
                        Trend.FLAT -> colors.muted
                    }
                    Text(delta, style = style.strong(color, 13.sp), maxLines = 1)
                    if (card.caption != null) Spacer(GlanceModifier.width(8.dp))
                }
                card.caption?.let { Text(it, style = style.plain(colors.muted, 13.sp), maxLines = 1) }
            }
        }
        val progress = card.progress
        if (bar > 0.dp && progress != null) {
            Spacer(GlanceModifier.height(10.dp))
            LinearProgressIndicator(
                progress = progress,
                modifier = GlanceModifier.fillMaxWidth().height(6.dp),
                color = colors.accent,
                backgroundColor = colors.track,
            )
        }
    }
}

@Composable
private fun Rows(card: RenderedCard.Rows, style: Style, room: DpSize) {
    val colors = style.colors
    val hasSubtitles = card.rows.any { it.subtitle != null }
    val rowHeight = if (hasSubtitles) 40.dp else 26.dp
    // Only whole rows are shown. A half visible one reads as a mistake.
    val visible = ((room.height - LIST_HEADER).value / rowHeight.value).toInt()
    if (visible < 1) {
        Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Text(card.title, style = style.strong(colors.accent, 12.sp), maxLines = 1)
            Text(card.rows.firstOrNull()?.title ?: card.empty, style = style.strong(colors.text, 13.sp), maxLines = 1)
        }
        return
    }
    Column(GlanceModifier.fillMaxSize()) {
        Box(GlanceModifier.fillMaxWidth().height(LIST_HEADER)) {
            Text(card.title, style = style.strong(colors.accent, 12.sp), maxLines = 1)
        }
        if (card.rows.isEmpty()) {
            Text(card.empty, style = style.plain(colors.muted, 14.sp), maxLines = 2)
        }
        card.rows.take(visible).forEach { row ->
            Row(
                GlanceModifier.fillMaxWidth().height(rowHeight).let { row.tap?.let { action -> it.tap(action, style) } ?: it },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(GlanceModifier.defaultWeight()) {
                    Text(row.title, style = style.strong(colors.text, 14.sp), maxLines = 1)
                    row.subtitle?.let { Text(it, style = style.plain(colors.muted, 12.sp), maxLines = 1) }
                }
                row.trailing?.let {
                    Spacer(GlanceModifier.width(10.dp))
                    Text(it, style = style.plain(colors.muted, 12.sp), maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun Quote(card: RenderedCard.Text, style: Style, room: DpSize) {
    val title = card.title.takeIf { room.height >= 60.dp }
    val size = when {
        room.width < 180.dp || room.height < 76.dp || card.text.length > 120 -> if (room.height < 60.dp) 13f else 15f
        room.height >= 140.dp && card.text.length <= 70 -> 26f
        else -> 20f
    }
    Column(GlanceModifier.fillMaxSize()) {
        title?.let {
            Text(it, style = style.strong(style.colors.accent, 12.sp), maxLines = 1)
            Spacer(GlanceModifier.height(6.dp))
        }
        val lines = ((room.height.value - if (title != null) 25f else 0f) / (size * LINE_HEIGHT)).toInt().coerceAtLeast(1)
        Text(card.text, style = style.strong(style.colors.text, size.sp), maxLines = lines)
    }
}

@Composable
private fun Photo(card: RenderedCard.Photo, state: WidgetState, style: Style, size: DpSize, padding: Dp, bottom: Dp) {
    val photo = state.photo
    Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
        if (photo != null) {
            Image(
                provider = ImageProvider(photo),
                contentDescription = card.title ?: LocalContext.current.getString(R.string.widget_photo),
                modifier = GlanceModifier.fillMaxSize().clipped(state.widget.theme.radius),
                contentScale = ContentScale.Crop,
            )
            if (card.title != null || card.text != null || bottom > 0.dp) {
                Box(GlanceModifier.fillMaxSize().background(ImageProvider(R.drawable.scrim)).clipped(state.widget.theme.radius)) {}
            }
        }
        // Over a photo the text is always light, because the scrim under it is always dark.
        val title = if (photo != null) ColorProvider(Color.White) else style.colors.text
        val text = if (photo != null) ColorProvider(Color(0xFFD4D4D8)) else style.colors.muted
        Column(GlanceModifier.fillMaxWidth().padding(padding).padding(bottom = bottom)) {
            card.title?.let { Text(it, style = style.strong(title, style.fit(it, size.width - padding * 2, 40.dp, max = 18f)), maxLines = 1) }
            if (size.height >= 100.dp) card.text?.let { Text(it, style = style.plain(text, 13.sp), maxLines = 2) }
        }
    }
}

/** Each half of the bar turns the page, which gives the small arrows a large target. */
@Composable
private fun DeckBar(state: WidgetState, style: Style, onPhoto: Boolean) {
    val active = if (onPhoto) ColorProvider(Color.White) else style.colors.accent
    val idle = if (onPhoto) ColorProvider(Color(0x80FFFFFF)) else style.colors.track
    val arrow = if (onPhoto) ColorProvider(Color.White) else style.colors.muted
    val inset = state.widget.theme.padding.dp.coerceAtLeast(8.dp)
    Row(GlanceModifier.fillMaxWidth().height(40.dp).padding(horizontal = inset), verticalAlignment = Alignment.CenterVertically) {
        Arrow(GlanceModifier.defaultWeight(), Alignment.CenterStart, R.drawable.ic_previous, R.string.widget_previous, -1, arrow, style)
        state.widget.cards.indices.forEach { index ->
            Box(GlanceModifier.padding(horizontal = 3.dp)) {
                Image(
                    provider = ImageProvider(R.drawable.dot),
                    contentDescription = null,
                    modifier = GlanceModifier.size(6.dp),
                    colorFilter = ColorFilter.tint(if (index == state.page) active else idle),
                )
            }
        }
        Arrow(GlanceModifier.defaultWeight(), Alignment.CenterEnd, R.drawable.ic_next, R.string.widget_next, 1, arrow, style)
    }
}

@Composable
private fun Arrow(
    modifier: GlanceModifier,
    alignment: Alignment,
    @DrawableRes icon: Int,
    description: Int,
    by: Int,
    color: ColorProvider,
    style: Style,
) {
    Box(modifier.height(40.dp).turnPage(by, style), contentAlignment = alignment) {
        Image(
            provider = ImageProvider(icon),
            contentDescription = LocalContext.current.getString(description),
            modifier = GlanceModifier.size(16.dp),
            colorFilter = ColorFilter.tint(color),
        )
    }
}

/** Shown until a template is chosen, or after the chosen one is deleted. */
@Composable
fun EmptyWidget(appWidgetId: Int) {
    val context = LocalContext.current
    val style = Style(context, Theme(), interactive = true)
    Box(
        modifier = GlanceModifier.fillMaxSize()
            .appWidgetBackground()
            .rounded(style.colors.background, 24)
            .padding(16.dp)
            .clickable(actionStartActivity(ConfigureActivity.intent(context, appWidgetId))),
        contentAlignment = Alignment.Center,
    ) {
        Text(context.getString(R.string.widget_choose), style = style.plain(style.colors.muted, 14.sp))
    }
}

private fun GlanceModifier.tap(action: TapAction, style: Style): GlanceModifier = when {
    !style.interactive -> this
    action is TapAction.Refresh -> clickable(actionRunCallback<RefreshAction>())
    action is TapAction.OpenUrl -> clickable(
        actionStartActivity(Intent(Intent.ACTION_VIEW, Uri.parse(action.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)),
    )
    else -> this
}

private fun GlanceModifier.turnPage(by: Int, style: Style): GlanceModifier =
    if (style.interactive) clickable(actionRunCallback<TurnPageAction>(actionParametersOf(TurnPageAction.BY to by))) else this

/** Any radius works from Android 12. Older versions can only pick from drawables made in advance. */
private fun GlanceModifier.rounded(color: ColorProvider, radius: Int): GlanceModifier =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        background(color).cornerRadius(radius.dp)
    } else {
        val drawable = ROUNDED.minBy { (size, _) -> kotlin.math.abs(size - radius) }.second
        background(ImageProvider(drawable), colorFilter = ColorFilter.tint(color))
    }

private fun GlanceModifier.clipped(radius: Int): GlanceModifier =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) cornerRadius(radius.dp) else this

private val ROUNDED = listOf(
    0 to R.drawable.card_0, 8 to R.drawable.card_8, 16 to R.drawable.card_16,
    24 to R.drawable.card_24, 32 to R.drawable.card_32, 48 to R.drawable.card_48,
)
private val LIST_HEADER = 24.dp
private val DECK_BAR = 22.dp

/** Height of a line of text relative to its size, with a little to spare. */
private const val LINE_HEIGHT = 1.3f
