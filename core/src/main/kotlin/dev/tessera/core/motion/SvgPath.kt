package dev.tessera.core.motion

import androidx.compose.remote.core.operations.PathData
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Collects a path in the form that the player reads. */
internal class PathBuilder {
    private var data = FloatArray(64)
    private var size = 0
    private var x = 0f
    private var y = 0f
    private var startX = 0f
    private var startY = 0f

    val isEmpty get() = size == 0

    private fun add(vararg values: Float) {
        if (size + values.size > data.size) data = data.copyOf(maxOf(data.size * 2, size + values.size))
        values.copyInto(data, size)
        size += values.size
    }

    fun move(toX: Float, toY: Float) {
        add(PathData.MOVE_NAN, toX, toY)
        x = toX
        y = toY
        startX = toX
        startY = toY
    }

    fun line(toX: Float, toY: Float) {
        add(PathData.LINE_NAN, x, y, toX, toY)
        x = toX
        y = toY
    }

    fun quad(x1: Float, y1: Float, toX: Float, toY: Float) {
        add(PathData.QUADRATIC_NAN, x, y, x1, y1, toX, toY)
        x = toX
        y = toY
    }

    fun cubic(x1: Float, y1: Float, x2: Float, y2: Float, toX: Float, toY: Float) {
        add(PathData.CUBIC_NAN, x, y, x1, y1, x2, y2, toX, toY)
        x = toX
        y = toY
    }

    fun close() {
        add(PathData.CLOSE_NAN)
        x = startX
        y = startY
    }

    fun rectangle(left: Float, top: Float, right: Float, bottom: Float, radius: Float) {
        val r = minOf(radius, (right - left) / 2, (bottom - top) / 2).coerceAtLeast(0f)
        val k = r * (1 - ROUND)
        move(left + r, top)
        line(right - r, top)
        if (r > 0) cubic(right - k, top, right, top + k, right, top + r)
        line(right, bottom - r)
        if (r > 0) cubic(right, bottom - k, right - k, bottom, right - r, bottom)
        line(left + r, bottom)
        if (r > 0) cubic(left + k, bottom, left, bottom - k, left, bottom - r)
        line(left, top + r)
        if (r > 0) cubic(left, top + k, left + k, top, left + r, top)
        close()
    }

    fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float) {
        val kx = rx * ROUND
        val ky = ry * ROUND
        move(cx, cy - ry)
        cubic(cx + kx, cy - ry, cx + rx, cy - ky, cx + rx, cy)
        cubic(cx + rx, cy + ky, cx + kx, cy + ry, cx, cy + ry)
        cubic(cx - kx, cy + ry, cx - rx, cy + ky, cx - rx, cy)
        cubic(cx - rx, cy - ky, cx - kx, cy - ry, cx, cy - ry)
        close()
    }

    /** A round shape with so many [petals]: a cookie, a clover, a sun or a flower, depending on how deep the dents are. [depth] is from 0 to 1. */
    fun flower(cx: Float, cy: Float, radius: Float, petals: Int, depth: Float) {
        val steps = petals * 8
        val turn = 2 * PI / steps
        fun at(i: Int) = i * turn - PI / 2
        fun reach(i: Int) = radius * (1 - depth / 2 + depth / 2 * cos(i * 2 * PI / 8))
        fun point(i: Int) = cx + reach(i) * cos(at(i)) to cy + reach(i) * sin(at(i))

        /** Where the outline goes at a point, as far as it gets in a third of a step. */
        fun way(i: Int): Pair<Double, Double> {
            val change = -radius * depth / 2 * petals * sin(i * 2 * PI / 8)
            val (x, y) = cos(at(i)) to sin(at(i))
            return (change * x - reach(i) * y) * turn / 3 to (change * y + reach(i) * x) * turn / 3
        }
        point(0).let { (x, y) -> move(x.toFloat(), y.toFloat()) }
        for (i in 0 until steps) {
            val (from, to) = point(i) to point(i + 1)
            val (start, stop) = way(i) to way(i + 1)
            cubic(
                (from.first + start.first).toFloat(), (from.second + start.second).toFloat(),
                (to.first - stop.first).toFloat(), (to.second - stop.second).toFloat(),
                to.first.toFloat(), to.second.toFloat(),
            )
        }
        close()
    }

    /** A curve through all points that does not swing past them. */
    fun smooth(points: List<Pair<Float, Float>>, from: Boolean = true) {
        if (from) points.first().let { move(it.first, it.second) }
        for (i in 0 until points.size - 1) {
            val (ax, ay) = points[i]
            val (bx, by) = points[i + 1]
            val before = points.getOrElse(i - 1) { points[i] }
            val after = points.getOrElse(i + 2) { points[i + 1] }
            val low = minOf(ay, by)
            val high = maxOf(ay, by)
            cubic(
                ax + (bx - before.first) / 6, (ay + (by - before.second) / 6).coerceIn(low, high),
                bx - (after.first - ax) / 6, (by - (after.second - ay) / 6).coerceIn(low, high),
                bx, by,
            )
        }
    }

    fun build(): FloatArray = data.copyOf(size)

    private companion object {
        const val ROUND = 0.5522848f
    }
}

/** Reads the `d` of an SVG path, with every command that SVG has. */
internal class SvgPath private constructor(private val text: String) {
    private var at = 0

    private fun read(): FloatArray {
        val path = PathBuilder()
        var x = 0f
        var y = 0f
        var startX = 0f
        var startY = 0f
        // The last control point, which S and T mirror.
        var controlX = 0f
        var controlY = 0f
        var last = ' '
        skip()
        while (at < text.length) {
            val char = text[at]
            val command = if (char.isLetter()) char.also { at++ } else when (last) {
                ' ', 'Z', 'z' -> throw FormulaException("A path has to start with M")
                'M' -> 'L'
                'm' -> 'l'
                else -> last
            }
            if (last == ' ' && command.uppercaseChar() != 'M') throw FormulaException("A path has to start with M")
            val dx = if (command.isLowerCase()) x else 0f
            val dy = if (command.isLowerCase()) y else 0f
            val curves = last.uppercaseChar()
            when (command.uppercaseChar()) {
                'M' -> {
                    x = dx + number()
                    y = dy + number()
                    startX = x
                    startY = y
                    path.move(x, y)
                }
                'L' -> {
                    x = dx + number()
                    y = dy + number()
                    path.line(x, y)
                }
                'H' -> {
                    x = dx + number()
                    path.line(x, y)
                }
                'V' -> {
                    y = dy + number()
                    path.line(x, y)
                }
                'C', 'S' -> {
                    val smooth = command.uppercaseChar() == 'S'
                    val mirrored = curves == 'C' || curves == 'S'
                    val x1 = if (!smooth) dx + number() else if (mirrored) 2 * x - controlX else x
                    val y1 = if (!smooth) dy + number() else if (mirrored) 2 * y - controlY else y
                    controlX = dx + number()
                    controlY = dy + number()
                    x = dx + number()
                    y = dy + number()
                    path.cubic(x1, y1, controlX, controlY, x, y)
                }
                'Q', 'T' -> {
                    val smooth = command.uppercaseChar() == 'T'
                    val mirrored = curves == 'Q' || curves == 'T'
                    controlX = if (!smooth) dx + number() else if (mirrored) 2 * x - controlX else x
                    controlY = if (!smooth) dy + number() else if (mirrored) 2 * y - controlY else y
                    x = dx + number()
                    y = dy + number()
                    path.quad(controlX, controlY, x, y)
                }
                'A' -> {
                    val rx = number()
                    val ry = number()
                    val turn = number()
                    val large = flag()
                    val sweep = flag()
                    val toX = dx + number()
                    val toY = dy + number()
                    arc(path, x, y, rx, ry, turn, large, sweep, toX, toY)
                    x = toX
                    y = toY
                }
                'Z' -> {
                    path.close()
                    x = startX
                    y = startY
                }
                else -> throw FormulaException("A path has no command \"$command\"")
            }
            last = command
            skip()
        }
        if (path.isEmpty) throw FormulaException("The path is empty")
        return path.build()
    }

    private fun skip() {
        while (at < text.length && (text[at].isWhitespace() || text[at] == ',')) at++
    }

    private fun number(): Float {
        skip()
        val found = NUMBER.matchAt(text, at)?.value ?: throw FormulaException("The path needs a number at \"${text.drop(at).take(12)}\"")
        at += found.length
        // Far outside of any widget. What is worked out with larger numbers can end up as no number at all, which means a command to the player.
        return found.toFloat().coerceIn(-FAR, FAR)
    }

    /** The two flags of an arc may be written without anything between them. */
    private fun flag(): Boolean {
        skip()
        return when (text.getOrNull(at++)) {
            '1' -> true
            '0' -> false
            else -> throw FormulaException("An arc in the path needs 0 or 1 for its flags")
        }
    }

    /** As cubic curves, by the method in the SVG specification (appendix B.2.4). */
    private fun arc(path: PathBuilder, x0: Float, y0: Float, radiusX: Float, radiusY: Float, turn: Float, large: Boolean, sweep: Boolean, x: Float, y: Float) {
        if (x0 == x && y0 == y) return
        var rx = abs(radiusX).toDouble()
        var ry = abs(radiusY).toDouble()
        if (rx == 0.0 || ry == 0.0) return path.line(x, y)
        val cosTurn = cos(Math.toRadians(turn.toDouble()))
        val sinTurn = sin(Math.toRadians(turn.toDouble()))
        val halfX = (x0 - x) / 2.0
        val halfY = (y0 - y) / 2.0
        val px = cosTurn * halfX + sinTurn * halfY
        val py = -sinTurn * halfX + cosTurn * halfY
        val scale = px * px / (rx * rx) + py * py / (ry * ry)
        if (scale > 1) {
            rx *= sqrt(scale)
            ry *= sqrt(scale)
        }
        val below = rx * rx * py * py + ry * ry * px * px
        val factor = sqrt(((rx * rx * ry * ry - below) / below).coerceAtLeast(0.0)) * if (large == sweep) -1 else 1
        val centerX = factor * rx * py / ry
        val centerY = -factor * ry * px / rx
        val cx = cosTurn * centerX - sinTurn * centerY + (x0 + x) / 2.0
        val cy = sinTurn * centerX + cosTurn * centerY + (y0 + y) / 2.0
        fun angle(ux: Double, uy: Double, vx: Double, vy: Double): Double {
            val dot = (ux * vx + uy * vy) / sqrt((ux * ux + uy * uy) * (vx * vx + vy * vy))
            return acos(dot.coerceIn(-1.0, 1.0)) * sign(ux * vy - uy * vx).let { if (it == 0.0) 1.0 else it }
        }
        val start = angle(1.0, 0.0, (px - centerX) / rx, (py - centerY) / ry)
        var delta = angle((px - centerX) / rx, (py - centerY) / ry, (-px - centerX) / rx, (-py - centerY) / ry)
        if (!sweep && delta > 0) delta -= 2 * PI
        if (sweep && delta < 0) delta += 2 * PI
        val step = delta / ARC_PARTS
        val k = 4.0 / 3 * tan(step / 4)
        fun put(ux: Double, uy: Double) =
            (cx + cosTurn * rx * ux - sinTurn * ry * uy).toFloat() to (cy + sinTurn * rx * ux + cosTurn * ry * uy).toFloat()
        for (i in 0 until ARC_PARTS) {
            val a = start + i * step
            val b = a + step
            val (x1, y1) = put(cos(a) - k * sin(a), sin(a) + k * cos(a))
            val (x2, y2) = put(cos(b) + k * sin(b), sin(b) - k * cos(b))
            val (toX, toY) = if (i == ARC_PARTS - 1) x to y else put(cos(b), sin(b))
            path.cubic(x1, y1, x2, y2, toX, toY)
        }
    }

    companion object {
        private const val FAR = 1e6f

        /** Always the same, however far an arc turns, so that one can morph into another. A whole turn needs four. */
        private const val ARC_PARTS = 4
        private val NUMBER = Regex("""[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?""")

        fun parse(d: String): FloatArray = SvgPath(d).read()
    }
}
