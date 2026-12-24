package dev.tessera.app.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.NoRippleOverride
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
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
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.Text
import androidx.glance.unit.ColorProvider
import dev.tessera.app.R
import dev.tessera.app.data.WidgetState
import dev.tessera.core.RenderedCard
import dev.tessera.core.RenderedColors
import dev.tessera.core.TapAction
import dev.tessera.core.Theme

/**
 * Draws a widget. The in-app preview runs this same function through the same RemoteViews
 * translation, so the two cannot drift apart. It passes `interactive = false`.
 */
@Composable
fun WidgetContent(state: WidgetState, interactive: Boolean = true) {
    val theme = state.widget.theme
    val context = LocalContext.current
    val size = LocalSize.current
    val card = state.card
    val isPhoto = card is RenderedCard.Photo && state.photo != null
    val palette = if (isPhoto) Palette.onPhoto(card.colors) else Palette.of(context, theme, card.colors)
    val style = Style(context, theme, palette, interactive)
    val isDeck = state.widget.cards.size > 1
    // One launcher row has no space for a page bar, so there a tap turns the page instead.
    val isCompact = size.height < 100.dp
    val hasBar = isDeck && !isCompact
    val padding = if (isCompact) theme.padding.dp.coerceAtMost(8.dp) else theme.padding.dp
    val hasButtons = card is RenderedCard.Metric && card.buttons.isNotEmpty()
    val bar = when {
        !hasBar -> 0.dp
        // Text may come close to the arrows, but what reacts to a tap may not overlap them.
        hasButtons -> (DECK_BAR_HEIGHT - padding).coerceAtLeast(DECK_BAR)
        else -> DECK_BAR
    }
    val room = DpSize(size.width - padding * 2, size.height - padding * 2 - bar)
    val metric = (card as? RenderedCard.Metric)?.let { MetricPlan(it, style, room) }

    Box(
        modifier = GlanceModifier.fillMaxSize()
            .appWidgetBackground()
            .rounded(style.colors.background, theme.radius)
            .let { if (isDeck && isCompact) it.turnPage(1, style) else it.tap(metric?.tap ?: card.tap, style) },
        contentAlignment = Alignment.TopEnd,
    ) {
        if (card is RenderedCard.Photo) {
            Photo(card, state, style, size, padding, bar)
        } else {
            Box(GlanceModifier.fillMaxSize().padding(padding).padding(bottom = bar)) {
                when (card) {
                    is RenderedCard.Metric -> Metric(card, metric!!, style)
                    is RenderedCard.Rows -> Rows(card, style, room)
                    is RenderedCard.Text -> Quote(card, style, room)
                    is RenderedCard.Photo -> Unit
                }
            }
        }
        if (hasBar) {
            Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                DeckBar(state, style)
            }
        }
        if (state.errors.isNotEmpty()) {
            // A photo can have any colour in this corner, so there the dot brings a background along.
            val plate = if (isPhoto) GlanceModifier.pill(style.colors.background) else GlanceModifier
            Box(GlanceModifier.padding(8.dp)) {
                Box(plate.padding(4.dp)) {
                    Image(
                        provider = ImageProvider(R.drawable.dot),
                        contentDescription = context.getString(R.string.widget_failed),
                        modifier = GlanceModifier.size(6.dp),
                        colorFilter = ColorFilter.tint(style.colors.warning),
                    )
                }
            }
        }
    }
}

@Composable
private fun Rows(card: RenderedCard.Rows, style: Style, room: DpSize) {
    val colors = style.colors
    val hasSubtitles = card.rows.any { it.subtitle != null }
    val rowHeight = if (hasSubtitles) (style.line(14.sp) + style.line(12.sp)).coerceAtLeast(40.dp) else style.line(14.sp).coerceAtLeast(26.dp)
    val header = style.line(12.sp) + 8.dp
    // Only whole rows are shown. A half visible one reads as a mistake.
    val visible = ((room.height - header).value / rowHeight.value).toInt()
    if (visible < 1) {
        Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            if (room.height >= style.line(12.sp) + style.line(13.sp)) Text(card.title, style = style.strong(colors.accent, 12.sp), maxLines = 1)
            Text(card.rows.firstOrNull()?.title ?: card.empty, style = style.strong(colors.value, 13.sp), maxLines = 1)
        }
        return
    }
    Column(GlanceModifier.fillMaxSize()) {
        Box(GlanceModifier.fillMaxWidth().height(header)) {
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
                    Text(row.title, style = style.strong(colors.value, 14.sp), maxLines = 1)
                    row.subtitle?.let { Text(it, style = style.plain(colors.muted, 12.sp), maxLines = 1) }
                }
                row.trailing?.let { trailing ->
                    Spacer(GlanceModifier.width(10.dp))
                    Text(
                        // The title takes what this leaves, so it may not take everything.
                        style.oneWay(style.shorten(trailing, 12.sp, room.width * 0.55f)),
                        GlanceModifier.semantics { contentDescription = trailing },
                        style = row.color?.let { style.strong(colors.of(it), 12.sp) } ?: style.plain(colors.muted, 12.sp),
                        maxLines = 1,
                    )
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
        val height = room.height - if (title != null) style.line(12.sp) + 9.dp else 0.dp
        val lines = (height / style.line(size.sp)).toInt().coerceAtLeast(1)
        Text(card.text, style = style.strong(style.colors.value, size.sp), maxLines = lines)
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
        Column(GlanceModifier.fillMaxWidth().padding(padding).padding(bottom = bottom)) {
            card.title?.let { Text(it, style = style.strong(style.colors.value, style.fit(it, size.width - padding * 2, 40.dp, max = 18f)), maxLines = 1) }
            if (size.height >= 100.dp) card.text?.let { Text(it, style = style.plain(style.colors.muted, 13.sp), maxLines = 2) }
        }
    }
}

/** Each half of the bar turns the page, which gives the small arrows a large target. */
@Composable
private fun DeckBar(state: WidgetState, style: Style) {
    val colors = style.colors
    val inset = state.widget.theme.padding.dp.coerceAtLeast(8.dp)
    Row(GlanceModifier.fillMaxWidth().height(DECK_BAR_HEIGHT).padding(horizontal = inset), verticalAlignment = Alignment.CenterVertically) {
        Arrow(GlanceModifier.defaultWeight(), Alignment.CenterStart, R.drawable.ic_previous, R.string.widget_previous, -1, style)
        state.widget.cards.indices.forEach { index ->
            Box(GlanceModifier.padding(horizontal = 3.dp)) {
                Image(
                    provider = ImageProvider(R.drawable.dot),
                    contentDescription = null,
                    modifier = GlanceModifier.size(6.dp),
                    colorFilter = ColorFilter.tint(if (index == state.page) colors.accent else colors.track),
                )
            }
        }
        Arrow(GlanceModifier.defaultWeight(), Alignment.CenterEnd, R.drawable.ic_next, R.string.widget_next, 1, style)
    }
}

@Composable
private fun Arrow(
    modifier: GlanceModifier,
    alignment: Alignment,
    @DrawableRes icon: Int,
    description: Int,
    by: Int,
    style: Style,
) {
    Box(modifier.height(DECK_BAR_HEIGHT).turnPage(by, style), contentAlignment = alignment) {
        Image(
            provider = ImageProvider(icon),
            contentDescription = LocalContext.current.getString(description),
            modifier = GlanceModifier.size(16.dp),
            colorFilter = ColorFilter.tint(style.colors.muted),
        )
    }
}

/** Shown until a template is chosen, or after the chosen one is deleted. */
@Composable
fun EmptyWidget(appWidgetId: Int) {
    val context = LocalContext.current
    val style = Style(context, Theme(), Palette.of(context, Theme(), RenderedColors()), interactive = true)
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

internal fun GlanceModifier.tap(action: TapAction, style: Style, @DrawableRes ripple: Int = NoRippleOverride): GlanceModifier {
    if (!style.interactive) return this
    val onClick = when (action) {
        TapAction.None -> return this
        TapAction.Refresh -> actionRunCallback<RefreshAction>()
        is TapAction.Count -> actionRunCallback<CountAction>(CountAction.parameters(action))
        is TapAction.OpenUrl ->
            actionStartActivity(Intent(Intent.ACTION_VIEW, Uri.parse(action.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    return clickable(onClick, ripple)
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

internal fun GlanceModifier.pill(color: ColorProvider): GlanceModifier =
    background(ImageProvider(R.drawable.pill), colorFilter = ColorFilter.tint(color))

private fun GlanceModifier.clipped(radius: Int): GlanceModifier =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) cornerRadius(radius.dp) else this

private val ROUNDED = listOf(
    0 to R.drawable.card_0, 8 to R.drawable.card_8, 16 to R.drawable.card_16,
    24 to R.drawable.card_24, 32 to R.drawable.card_32, 48 to R.drawable.card_48,
)

/** How far the page bar pushes up what is above it, and how much of the card it takes taps from. */
private val DECK_BAR = 22.dp
private val DECK_BAR_HEIGHT = 40.dp
