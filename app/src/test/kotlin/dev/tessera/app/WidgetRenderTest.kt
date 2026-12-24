package dev.tessera.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.view.children
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import dev.tessera.app.data.WidgetState
import dev.tessera.app.ui.loadPresets
import dev.tessera.app.ui.previewViews
import dev.tessera.app.widget.WidgetContent
import dev.tessera.core.ChartKind
import dev.tessera.core.CounterReset
import dev.tessera.core.FontChoice
import dev.tessera.core.FormatContext
import dev.tessera.core.RenderedButton
import dev.tessera.core.RenderedCard
import dev.tessera.core.RenderedChart
import dev.tessera.core.RenderedColors
import dev.tessera.core.RenderedWidget
import dev.tessera.core.Renderer
import dev.tessera.core.SourceSnapshot
import dev.tessera.core.TapAction
import dev.tessera.core.Theme
import dev.tessera.core.ThemeMode
import dev.tessera.core.Trend
import dev.tessera.core.WidgetColor
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.ZoneId
import java.util.Locale

@OptIn(ExperimentalGlanceRemoteViewsApi::class)
/** Draws every preset the way a launcher would. The pictures end up in `app/build/widgets`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xhdpi")
class WidgetRenderTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val density = app.resources.displayMetrics.density
    private val output = File("build/widgets").apply { mkdirs() }
    private val sizes = listOf(DpSize(110.dp, 56.dp), DpSize(340.dp, 84.dp), DpSize(160.dp, 160.dp), DpSize(340.dp, 160.dp), DpSize(340.dp, 260.dp))
    private val format = FormatContext(Locale.forLanguageTag("en-IN"), ZoneId.of("Asia/Kolkata"), 1_798_000_000_000L)
    private val device = SourceSnapshot(
        Json.parseToJsonElement("""{"battery":{"level":81,"charging":false},"alarm":{"next":1798075800000}}"""), format.now,
    )

    private val photo = Bitmap.createBitmap(900, 600, Bitmap.Config.ARGB_8888).also {
        val sky = LinearGradient(0f, 0f, 0f, 600f, Color.rgb(37, 99, 235), Color.rgb(253, 186, 116), Shader.TileMode.CLAMP)
        Canvas(it).drawPaint(Paint().apply { shader = sky })
    }

    @Test fun everyPresetAtEverySize() = runBlocking {
        loadPresets(app).forEach { preset ->
            val widget = Renderer.render(preset.template, mapOf("phone" to device), format, useSamples = true)
            widget.cards.forEachIndexed { page, card ->
                sizes.forEach { size ->
                    val state = WidgetState(widget, page, photo.takeIf { card is RenderedCard.Photo }, emptyMap(), emptySet())
                    val view = draw(state, size, "${preset.template.name}-$page-${size.width.value.toInt()}x${size.height.value.toInt()}")
                    val expected = when (card) {
                        is RenderedCard.Metric -> card.value
                        is RenderedCard.Rows -> card.title
                        is RenderedCard.Text -> card.text
                        is RenderedCard.Photo -> card.title!!
                    }
                    val where = "${preset.template.name} page $page at $size"
                    if (size.height > 100.dp) assertTrue("$expected is missing in $where", leaves(view).any { it is TextView && it.text.toString() == expected })
                    assertTrue("$where is empty", leaves(view).any { it is TextView })
                    leaves(view).forEach { assertFullyVisible(it, where) }
                    assertRounded(view, preset.template.theme.radius, where)
                }
            }
        }
    }

    @Config(sdk = [26, 36])
    @Test fun `buttons are easy to hit and clear of the page arrows`() = runBlocking {
        val decks = listOf(0, 8, 16, 32).map { state(sans.copy(padding = it), everything, status) }
        (decks + state(sans, glasses) + state(sans, tooLong)).forEach { state ->
            sizes.forEach { size ->
                val view = layOut(interactiveViews(state, size), size)
                val labels = (state.card as RenderedCard.Metric).buttons.map { it.label }
                val buttons = leaves(view).filter { it.contentDescription in labels }.map { it.tapArea() }
                val arrows = listOf("Previous card", "Next card").mapNotNull { find(view) { v -> v.contentDescription == it }?.tapArea() }
                val where = "with padding ${state.widget.theme.padding} at $size"
                assertNotEquals("One of several buttons says too little $where", 1, buttons.size)
                if (size.width > 200.dp && (state.card != tooLong || size.height > 100.dp)) assertEquals("Every button is there $where", labels.size, buttons.size)
                buttons.forEachIndexed { index, button ->
                    assertTrue("$button is too small $where", button.height() >= 40 * density && button.width() >= 44 * density)
                    (arrows + buttons.drop(index + 1)).forEach { assertFalse("$button overlaps $it $where", Rect.intersects(button, it)) }
                }
            }
        }
    }

    @Test fun `a widget too small for its only button does the same when tapped anywhere`() = runBlocking {
        val coffee = metric("Coffee today", "2 cups", buttons = listOf(RenderedButton("Add another cup", add.tap)))
        suspend fun tapped(card: RenderedCard, size: DpSize = DpSize(110.dp, 56.dp)): String {
            shadowOf(app).clearBroadcastIntents()
            find(interactiveViews(state(sans, card), size)) { it.hasOnClickListeners() }!!.performClick()
            return shadowOf(app).broadcastIntents.single().extras.toString()
        }
        assertTrue("CountAction" in tapped(coffee))
        assertTrue("With two there is no telling which", "RefreshAction" in tapped(coffee.copy(buttons = coffee.buttons + coffee.buttons)))
        assertTrue("With room for the button, the card is still for refreshing", "RefreshAction" in tapped(coffee, DpSize(160.dp, 160.dp)))
    }

    private suspend fun interactiveViews(state: WidgetState, size: DpSize): View =
        GlanceRemoteViews().compose(app, size) { WidgetContent(state) }.remoteViews.apply(app, FrameLayout(app))

    private fun find(view: View, matches: (View) -> Boolean): View? =
        if (matches(view)) view else (view as? ViewGroup)?.children?.firstNotNullOfOrNull { find(it, matches) }

    /** The bounds of whatever reacts when this is tapped. */
    private fun View.tapArea(): Rect {
        val target = generateSequence(this) { it.parent as? View }.first { it.hasOnClickListeners() }
        return Rect().also { target.getGlobalVisibleRect(it) }
    }

    private fun layOut(view: View, size: DpSize): FrameLayout = FrameLayout(app).apply {
        layoutDirection = app.resources.configuration.layoutDirection
        addView(view)
        val (width, height) = (size.width.value * density).toInt() to (size.height.value * density).toInt()
        measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        layout(0, 0, width, height)
    }

    private suspend fun draw(state: WidgetState, size: DpSize, name: String): View {
        val frame = layOut(previewViews(app, state, size).apply(app, FrameLayout(app)), size)
        val bitmap = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
        frame.draw(Canvas(bitmap))
        File(output, name.replace(' ', '-').lowercase() + ".png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return frame
    }

    private val spark = listOf(41.0, 44.0, 43.0, 47.0, 52.0, 49.0, 48.0, 55.0, 61.0, 58.0, 63.0, 66.0)
    private val add = RenderedButton("+1", TapAction.Count("water", CounterReset.DAILY, 1.0))
    private val takeOff = RenderedButton("−1", TapAction.Count("water", CounterReset.DAILY, -1.0))
    private val reset = RenderedButton("Reset", TapAction.Count("water", CounterReset.DAILY, null))
    private val glasses = metric(
        "Water", "5", caption = "of 8 glasses", progress = 0.625f, buttons = listOf(takeOff, add),
        chart = RenderedChart(listOf(3.0, 8.0, 6.0, 0.0, 7.0, 8.0, 4.0, 8.0, 8.0, 5.0), ChartKind.BARS),
    )
    private val price = metric("Gold / oz", "₹3,84,250", delta = "+0.84%", caption = "09:56", chart = RenderedChart(spark, ChartKind.LINE))
    private val everything = metric(
        "Focus", "3h 40m", delta = "+25m", caption = "since yesterday", progress = 0.7f,
        chart = RenderedChart(spark, ChartKind.LINE), buttons = listOf(takeOff, add, reset),
    )
    private val tooLong = metric(
        "Time spent outside the office this week", "1,234,567.89 km", delta = "+1,204.55 km", caption = "compared with the week before last",
        progress = 1f, chart = RenderedChart(spark, ChartKind.LINE),
        buttons = listOf("Add another fifteen minutes", "Take it off again", "Start over").map { RenderedButton(it, TapAction.Refresh) },
    )
    private val status = RenderedCard.Rows(
        title = "Services",
        rows = listOf(
            RenderedCard.Rows.Row("Payments", null, "Operational", null, WidgetColor.Named.GREEN),
            RenderedCard.Rows.Row("Email", null, "Delayed", null, WidgetColor.Named.YELLOW),
            RenderedCard.Rows.Row("Search", null, "Down", null, WidgetColor.Named.RED),
            RenderedCard.Rows.Row("Backups", null, "Paused since Tuesday evening", null),
        ),
        empty = "Nothing here",
        tap = TapAction.Refresh,
    )
    private val sans = Theme(accent = "#A5B4FC")

    private fun metric(
        label: String, value: String, delta: String? = null, caption: String? = null, progress: Float? = null,
        chart: RenderedChart? = null, buttons: List<RenderedButton> = emptyList(), tap: TapAction = TapAction.Refresh,
    ) = RenderedCard.Metric(label, value, delta, if (delta == null) Trend.FLAT else Trend.UP, caption, progress, tap, chart, buttons)

    private fun state(theme: Theme, vararg cards: RenderedCard, page: Int = 0, failed: Boolean = false) =
        WidgetState(RenderedWidget("Test", theme, cards.toList()), page, null, if (failed) mapOf("a" to "Offline") else emptyMap(), emptySet())

    private suspend fun check(name: String, state: WidgetState) = sizes.forEach { size ->
        val view = draw(state, size, "$name-${size.width.value.toInt()}x${size.height.value.toInt()}")
        val where = "$name at $size"
        val value = when (val card = state.card) {
            is RenderedCard.Metric -> card.value
            is RenderedCard.Rows -> card.rows[0].title
            is RenderedCard.Photo -> card.title
            is RenderedCard.Text -> card.text
        }
        val shown = leaves(view).filterIsInstance<TextView>().map { it.text.toString().filterNot(Character::isIdentifierIgnorable) }
        assertTrue("$value is missing in $where: $shown", value in shown)
        leaves(view).forEach { assertFullyVisible(it, where) }
    }

    @Test fun `charts and buttons at every size`() = runBlocking {
        check("new-glasses", state(sans.copy(accent = "#7DD3FC"), glasses))
        check("new-glasses-deck", state(sans.copy(mode = ThemeMode.LIGHT, accent = "#2563EB"), glasses, price, status))
        check("new-price", state(Theme(ThemeMode.OLED, "#F5C451", FontChoice.MONO), price))
        check("new-price-light", state(Theme(ThemeMode.LIGHT, "#0F766E"), price))
        check("new-everything", state(sans, everything))
        check("new-everything-deck", state(sans.copy(padding = 8), status, everything, page = 1))
        check("new-too-long", state(sans, tooLong))
        check("new-only-chart", state(sans, metric("Visitors", "1,204", chart = RenderedChart(spark, ChartKind.BARS))))
        check("new-one-button", state(sans, metric("Coffee", "2", buttons = listOf(RenderedButton("Add a cup", add.tap)))))
        check("new-flat-line", state(sans, metric("Rate", "4.25%", caption = "Unchanged", chart = RenderedChart(List(8) { 4.25 }, ChartKind.LINE))))
        check("new-flat-bars", state(sans, metric("Runs", "0", caption = "this week", chart = RenderedChart(List(7) { 0.0 }, ChartKind.BARS))))
        check("new-negative-bars", state(sans, metric("Balance", "−12", chart = RenderedChart(listOf(4.0, 9.0, -3.0, 6.0, 0.0, -12.0), ChartKind.BARS))))
        val trip = RenderedCard.Photo("local:1", "Weekend plans", "Out of signal", TapAction.Refresh)
        check("new-photo-deck", state(sans, trip, status, failed = true).copy(photo = photo))
        check("new-list", state(sans, status))
        check("new-list-light", state(sans.copy(mode = ThemeMode.LIGHT), status))
    }

    @Test fun `coloured cards in every theme`() = runBlocking {
        val backgrounds = WidgetColor.Named.entries.associateBy { it.name.lowercase() } +
            listOf("E5484D", "7CFFB2", "808080", "F5F0E8").associateWith { WidgetColor.Rgb(it.toInt(16)) }
        listOf(ThemeMode.DARK, ThemeMode.OLED, ThemeMode.LIGHT).forEach { mode ->
            backgrounds.forEach { (name, color) ->
                val card = everything.copy(buttons = listOf(takeOff, add), colors = RenderedColors(background = color))
                check("color-$name-${mode.name.lowercase()}", state(sans.copy(mode = mode), card, status, failed = true))
            }
        }
    }

    @Test fun `large text`() = runBlocking {
        RuntimeEnvironment.setFontScale(1.3f)
        check("large-glasses", state(sans, glasses))
        check("large-everything-deck", state(sans, everything, status))
        check("large-price", state(sans, price))
        check("large-too-long", state(sans, tooLong))
        check("large-list", state(sans, status))
    }

    @Config(sdk = [26])
    @Test fun `the oldest Android`() = runBlocking {
        check("old-everything", state(sans.copy(mode = ThemeMode.SYSTEM), everything))
        check("old-glasses", state(sans, glasses.copy(colors = RenderedColors(background = WidgetColor.Named.BLUE)), status))
        check("old-list", state(sans.copy(mode = ThemeMode.LIGHT), status))
    }

    @Config(qualifiers = "+ar-ldrtl")
    @Test fun `right to left`() = runBlocking {
        assertEquals(View.LAYOUT_DIRECTION_RTL, app.resources.configuration.layoutDirection)
        check("rtl-everything", state(sans, everything))
        check("rtl-price", state(sans, price, status))
        check("rtl-list", state(sans, status))
    }

    /** All text, and everything else that has a description: charts, progress bars and icons. */
    private fun leaves(view: View): List<View> = when {
        // Before Android 12, Glance uses empty ones to give other views their size.
        view is TextView -> listOfNotNull(view.takeIf { view.text.isNotEmpty() })
        view.contentDescription != null -> listOf(view)
        view is ViewGroup -> view.children.flatMap { leaves(it) }.toList()
        else -> emptyList()
    }

    /** Catches content that was laid out but pushed past an edge, or squeezed below its own height. */
    private fun assertFullyVisible(view: View, where: String) {
        val what = (view as? TextView)?.text ?: view.contentDescription
        val visible = Rect()
        assertTrue("$what is outside $where", view.getGlobalVisibleRect(visible))
        val needed = if (view is TextView) view.layout.height else view.height.coerceAtLeast(1)
        assertTrue("$what is cut off in $where: ${visible.height()} of $needed px", visible.height() >= needed)
    }

    private fun assertRounded(frame: View, radius: Int, where: String) {
        val background = frame.findViewById<View>(android.R.id.background)
        val outline = Outline().also { background.outlineProvider.getOutline(background, it) }
        assertTrue("$where is not clipped", background.clipToOutline)
        assertEquals(where, radius * density, outline.radius, 0.5f)
    }
}
