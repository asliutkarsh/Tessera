package dev.tessera.app.widget

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.os.SystemClock as BootClock
import android.util.SizeF
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.RemoteViews
import androidx.compose.remote.core.SystemClock
import androidx.compose.remote.core.operations.Theme
import androidx.compose.remote.player.core.RemoteDocument
import androidx.compose.remote.player.core.platform.AndroidRemoteContext
import dev.tessera.app.R
import dev.tessera.core.motion.ClockText
import dev.tessera.core.motion.Drawing
import dev.tessera.core.motion.Font
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A moving widget for phones without the player of Android 16: pictures that the launcher fades into each other. All of
 * them together may only take up so much memory. That is enough for a few seconds, of which the end flows into the beginning.
 */
class Flipbook(private val context: Context) {
    private val metrics = context.resources.displayMetrics
    private val pictureSeconds = context.resources.getInteger(R.integer.picture_millis) / 1000.0

    /** Without a [loop], in seconds, it is a single picture. */
    fun views(drawing: Drawing, size: SizeF, loop: Double?): RemoteViews {
        val (width, height) = size.width * metrics.density to size.height * metrics.density
        val budget = 6f * metrics.widthPixels * metrics.heightPixels * BUDGET
        // Without transparent parts there is a format that takes half as much.
        val isSolid = CLIPS_ITSELF && !drawing.isSeeThrough
        val pictures = budget / (width * height * if (isSolid) 2 else 4)
        // Sharp if there is only one, and otherwise as small as still looks good.
        val scale = if (loop == null) 1f else sqrt(pictures / WANTED).coerceIn(SMALLEST, LARGEST)
        val count = if (loop == null) 1 else (loop / pictureSeconds).roundToInt().coerceIn(1, (pictures / (scale * scale)).toInt().coerceIn(1, WANTED))

        val views = RemoteViews(context.packageName, if (count == 1) R.layout.widget_still else R.layout.widget_flipbook)
        views.removeAllViews(R.id.stage)
        pictures(drawing.bytes, (width * scale).roundToInt(), (height * scale).roundToInt(), count, loop ?: 0.0, isSolid).forEach { picture ->
            views.addView(R.id.stage, RemoteViews(context.packageName, R.layout.widget_picture).apply { setImageViewBitmap(R.id.picture, picture) })
        }
        views.removeAllViews(R.id.clocks)
        drawing.clocks.forEach { views.addView(R.id.clocks, clock(it, size)) }
        return views
    }

    /** Lets time pass between the pictures, as far as the drawing can tell. */
    private class Time(private val start: Instant) : Clock() {
        var passed: Duration = Duration.ZERO
        override fun instant(): Instant = start + passed
        override fun getZone(): ZoneId = ZoneId.systemDefault()
        override fun withZone(zone: ZoneId?) = this
    }

    // Google keeps the player for its own libraries for now, so another version may need changes here.
    @SuppressLint("RestrictedApi")
    internal fun pictures(bytes: ByteArray, width: Int, height: Int, count: Int, loop: Double, isSolid: Boolean = CLIPS_ITSELF): List<Bitmap> {
        val time = Time(Instant.now())
        // Both of them look at the clock.
        val clock = SystemClock(time)
        val player = AndroidRemoteContext(clock)
        player.density = metrics.density
        val document = RemoteDocument(bytes.inputStream(), clock)
        document.initializeContext(player)
        fun canvas(width: Int, height: Int) = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        fun Bitmap.paint(at: Double) = apply {
            time.passed = Duration.ofMillis((at * 1000).toLong())
            eraseColor(0)
            player.useCanvas(Canvas(this))
            document.paint(player, Theme.UNSPECIFIED)
        }
        // With all of the loop there, the last picture is followed by the first one anyway.
        val isWhole = count * pictureSeconds > loop - pictureSeconds
        val step = if (isWhole) loop / count else pictureSeconds
        val part = if (isWhole) {
            0 until count
        } else {
            val sketch = canvas(SKETCH, SKETCH * height / width).paint(0.0)
            bestPart(count, (min(loop, LONGEST_SEARCH) / step).toInt()) { i ->
                sketch.paint(step * i)
                IntArray(sketch.width * sketch.height).also { sketch.getPixels(it, 0, sketch.width, 0, 0, sketch.width, sketch.height) }
            }
        }
        val blended = if (isWhole) 0 else BLENDED
        // What it needs to know about its size is only there from the second time on.
        val picture = canvas(width, height).paint(0.0)
        val earlier = if (blended > 0) canvas(width, height) else null
        return part.map { i ->
            picture.paint(step * i)
            val turn = i - (part.last - blended)
            if (earlier != null && turn > 0) {
                // From here on it turns into what would have come before the first picture.
                earlier.paint(step * (i - part.count()))
                Canvas(picture).drawBitmap(earlier, 0f, 0f, Paint().apply { alpha = 255 * turn / (blended + 1) })
            }
            if (!isSolid) return@map picture.copy(Bitmap.Config.ARGB_8888, false)
            // Half the bytes, and so twice as many pictures. Mixing neighbouring pixels keeps the gradients smooth.
            Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.RGB_565).also { Canvas(it).drawBitmap(picture, 0f, 0f, Paint(Paint.DITHER_FLAG)) }
        }
    }

    /** The pictures out of the first [starts] and those after them that end most like they begin, so that the seam is hard to see. */
    private fun bestPart(count: Int, starts: Int, sketch: (Int) -> IntArray): IntRange {
        val sketches = List(starts + count + 1, sketch)
        return (0..starts).flatMap { start -> (count * 2 / 3..count).map { start until start + it } }.minBy { part ->
            val (from, to) = sketches[part.first] to sketches[part.last + 1]
            from.indices.sumOf { i -> (0..16 step 8).sumOf { abs((from[i] shr it and 255) - (to[i] shr it and 255)) } }
        }
    }

    /** A clock cannot be part of the pictures, because it has to be right all the time. */
    private fun clock(clock: ClockText, size: SizeF): RemoteViews {
        val ticker = clock.ticker
        val views = RemoteViews(context.packageName, if (ticker == null) R.layout.widget_clock else R.layout.widget_ticker)
        val id = when {
            clock.font == Font.SERIF -> R.id.clock_serif
            clock.font == Font.MONO -> R.id.clock_mono
            clock.weight < 250 -> R.id.clock_thin
            clock.weight < 350 -> R.id.clock_light
            clock.weight < 450 -> R.id.clock_regular
            clock.weight < 600 -> R.id.clock_medium
            clock.weight < 800 -> R.id.clock_bold
            else -> R.id.clock_black
        }
        val textSize = clock.size * metrics.density
        val ascent = Paint().apply {
            this.textSize = textSize
            typeface = Stages.typeface(clock.font, clock.weight, false)
        }.fontMetrics.ascent
        val width = size.width * metrics.density
        val x = clock.x * metrics.density
        val top = (clock.baseline * metrics.density + ascent).roundToInt()
        views.setViewVisibility(id, View.VISIBLE)
        if (ticker == null) {
            views.setCharSequence(id, "setFormat12Hour", clock.pattern)
            views.setCharSequence(id, "setFormat24Hour", clock.pattern)
        } else {
            views.setChronometer(id, BootClock.elapsedRealtime() + ticker.since - System.currentTimeMillis(), null, true)
            views.setChronometerCountDown(id, ticker.down)
        }
        views.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_PX, textSize)
        views.setTextColor(id, clock.color)
        val (gravity, left, right) = when (clock.anchor) {
            ClockText.Anchor.START -> Triple(Gravity.START, x, 0f)
            ClockText.Anchor.MIDDLE -> Triple(Gravity.CENTER_HORIZONTAL, (2 * x - width).coerceAtLeast(0f), (width - 2 * x).coerceAtLeast(0f))
            ClockText.Anchor.END -> Triple(Gravity.END, 0f, width - x)
        }
        views.setInt(R.id.clock_place, "setGravity", gravity or Gravity.TOP)
        views.setViewPadding(R.id.clock_place, left.roundToInt(), top, right.roundToInt(), 0)
        return views
    }

    companion object {
        /** Since Android 12 a layout can round its own corners. Before that the pictures need transparent ones. */
        val CLIPS_ITSELF = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

        /** The share of what Android allows for one widget. */
        private const val BUDGET = 0.85f

        /** Enough pictures for about four seconds. */
        private const val WANTED = 28
        private const val SMALLEST = 0.48f

        /** The width in pixels at which pictures are compared, and how many seconds of a long loop. */
        private const val SKETCH = 64
        private const val LONGEST_SEARCH = 8.0
        private const val BLENDED = 3
        private const val LARGEST = 0.75f
    }
}
