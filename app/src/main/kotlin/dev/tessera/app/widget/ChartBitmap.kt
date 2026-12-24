package dev.tessera.app.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import dev.tessera.core.ChartKind
import dev.tessera.core.RenderedChart
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * RemoteViews cannot draw paths, so a chart is a picture. It holds only how opaque each pixel is and gets its colour
 * where it is shown: that takes a quarter of the memory, and one picture serves both light and dark.
 */
internal fun chartBitmap(chart: RenderedChart, width: Int, height: Int, density: Float): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
    val canvas = Canvas(bitmap)
    when (chart.kind) {
        ChartKind.LINE -> drawLine(canvas, chart.points, width.toFloat(), height.toFloat(), density)
        ChartKind.BARS -> drawBars(canvas, chart.points, width.toFloat(), height.toFloat(), density)
    }
    return bitmap
}

/** A line shows how a value moves, so it runs from its lowest to its highest point rather than from zero. */
private fun drawLine(canvas: Canvas, points: List<Double>, width: Float, height: Float, density: Float) {
    val dot = 3f * density
    val gap = 2f * density
    val left = density
    val right = width - dot
    val top = dot
    // Space under the lowest point lets the fade show there too.
    val bottom = height * 0.86f - dot
    val low = points.min()
    val range = points.max() - low
    val step = (right - left) / (points.size - 1)
    val ys = points.map { if (range == 0.0) (top + bottom) / 2 else bottom - ((it - low) / range).toFloat() * (bottom - top) }

    val line = Path().apply {
        moveTo(left, ys[0])
        val slopes = slopes(ys)
        for (i in 0 until ys.lastIndex) {
            val x = left + i * step
            cubicTo(x + step / 3, ys[i] + slopes[i] / 3, x + step * 2 / 3, ys[i + 1] - slopes[i + 1] / 3, x + step, ys[i + 1])
        }
    }
    val fade = Path(line).apply {
        lineTo(right, height)
        lineTo(left, height)
        close()
    }
    canvas.drawPath(fade, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, ys.min(), 0f, height, Color.argb(80, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP)
    })
    // Without this the shade under a line, and most of all under a level one, ends in hard edges and looks like a box.
    val swell = IntArray(9) { Color.argb((255 * sin(PI * it / 8)).roundToInt(), 0, 0, 0) }
    canvas.drawRect(0f, 0f, width, height, Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        shader = LinearGradient(left, 0f, right, 0f, swell, null, Shader.TileMode.CLAMP)
    })
    canvas.drawPath(line, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    })
    val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
    canvas.drawCircle(right, ys.last(), dot + gap, clear)
    canvas.drawCircle(right, ys.last(), dot, Paint(Paint.ANTI_ALIAS_FLAG))
}

/** How steep a curve is at each point, chosen so that it never swings past the points it connects. */
private fun slopes(ys: List<Float>): List<Float> {
    val steps = ys.zipWithNext { a, b -> b - a }
    return ys.indices.map { i ->
        val before = steps.getOrElse(i - 1) { steps.first() }
        val after = steps.getOrElse(i) { steps.last() }
        if (before * after <= 0) 0f else 2 * before * after / (before + after)
    }
}

/** A bar shows how much, so it always starts at zero. */
private fun drawBars(canvas: Canvas, all: List<Double>, width: Float, height: Float, density: Float) {
    val points = all.takeLast((width / (4 * density)).toInt())
    val pitch = width / points.size
    val bar = min(pitch * 0.62f, 12 * density)
    // The outer bars touch the edges, so the chart lines up with the text around it.
    val step = (width - bar) / (points.size - 1)
    val high = max(points.max(), 0.0)
    val low = min(points.min(), 0.0)
    // A zero is drawn as a stub, so that it does not look like a day that is missing.
    val stub = 2 * density
    val room = height - stub
    val scale = if (high == low) 0f else (room / (high - low)).toFloat()
    val zero = if (high == low) height else stub + high.toFloat() * scale
    val radius = min(bar / 2, 3 * density)
    points.forEachIndexed { i, value ->
        val left = i * step
        val length = max(abs(value).toFloat() * scale, stub)
        val path = Path().apply {
            if (value < 0) {
                addRoundRect(left, zero, left + bar, zero + length, floatArrayOf(0f, 0f, 0f, 0f, radius, radius, radius, radius), Path.Direction.CW)
            } else {
                addRoundRect(left, zero - length, left + bar, zero, floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f), Path.Direction.CW)
            }
        }
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { alpha = if (i == points.lastIndex) 255 else 100 })
    }
}
