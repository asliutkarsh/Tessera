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
import android.widget.ProgressBar
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.robolectric.RuntimeEnvironment
import dev.tessera.app.data.WidgetState
import dev.tessera.app.ui.loadPresets
import dev.tessera.app.ui.previewViews
import dev.tessera.core.FormatContext
import dev.tessera.core.RenderedCard
import dev.tessera.core.Renderer
import dev.tessera.core.SourceSnapshot
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.ZoneId
import java.util.Locale

/** Draws every preset the way a launcher would. The pictures end up in `app/build/widgets`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xhdpi")
class WidgetRenderTest {
    private val app: Application = RuntimeEnvironment.getApplication()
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

    private suspend fun draw(state: WidgetState, size: DpSize, name: String): View {
        val density = app.resources.displayMetrics.density
        val width = (size.width.value * density).toInt()
        val height = (size.height.value * density).toInt()
        val frame = FrameLayout(app)
        frame.addView(previewViews(app, state, size).apply(app, frame))
        frame.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        frame.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        frame.draw(Canvas(bitmap))
        File(output, name.replace(' ', '-').lowercase() + ".png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return frame
    }

    private fun leaves(view: View): List<View> = when (view) {
        is TextView, is ProgressBar -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { leaves(view.getChildAt(it)) }
        else -> emptyList()
    }

    /** Catches content that was laid out but pushed past an edge, or squeezed below its own height. */
    private fun assertFullyVisible(view: View, where: String) {
        val what = (view as? TextView)?.text ?: "The progress bar"
        val visible = Rect()
        assertTrue("$what is outside $where", view.getGlobalVisibleRect(visible))
        val needed = if (view is TextView) view.layout.height else (6 * app.resources.displayMetrics.density).toInt()
        assertTrue("$what is cut off in $where: ${visible.height()} of $needed px", visible.height() >= needed)
    }

    private fun assertRounded(frame: View, radius: Int, where: String) {
        val background = frame.findViewById<View>(android.R.id.background)
        val outline = Outline().also { background.outlineProvider.getOutline(background, it) }
        assertTrue("$where is not clipped", background.clipToOutline)
        assertEquals(where, radius * app.resources.displayMetrics.density, outline.radius, 0.5f)
    }
}
