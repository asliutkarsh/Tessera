package dev.tessera.core.motion

import androidx.compose.remote.core.operations.PathData
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.math.roundToInt

class SvgPathTest {
    /** One command as the player reads it: a letter and the points after it, without the point it starts from. */
    private data class Step(val letter: Char, val points: List<Float>)

    private fun read(path: FloatArray): List<Step> {
        val steps = mutableListOf<Step>()
        var start = listOf(0f, 0f)
        var at = 0
        var x = 0f
        var y = 0f
        while (at < path.size) {
            val (letter, count) = when (path[at++].toRawBits()) {
                PathData.MOVE_NAN.toRawBits() -> 'M' to 2
                PathData.LINE_NAN.toRawBits() -> 'L' to 4
                PathData.QUADRATIC_NAN.toRawBits() -> 'Q' to 6
                PathData.CUBIC_NAN.toRawBits() -> 'C' to 8
                PathData.CLOSE_NAN.toRawBits() -> 'Z' to 0
                else -> throw AssertionError("The player has no such command at ${at - 1}")
            }
            val all = path.slice(at until at + count)
            at += count
            assertTrue("$letter holds only numbers", all.all { it.isFinite() })
            if (count > 2) assertEquals("$letter starts where the last one ended", listOf(x, y), all.take(2))
            if (count > 0) {
                x = all[all.size - 2]
                y = all.last()
            }
            if (letter == 'M') start = all
            if (letter == 'Z') start.let { (startX, startY) -> x = startX; y = startY }
            steps += Step(letter, if (count > 2) all.drop(2) else all)
        }
        return steps
    }

    private fun steps(d: String): String = read(SvgPath.parse(d)).joinToString(" ") { step ->
        (listOf(step.letter) + step.points.map { ((it * 100).roundToInt() / 100.0).toString().removeSuffix(".0") }).joinToString(" ")
    }

    private fun failure(d: String): String {
        try {
            SvgPath.parse(d)
        } catch (e: FormulaException) {
            return e.message!!
        }
        throw AssertionError("$d should have failed")
    }

    @Test fun `every command works from the edge and from where the pen is`() {
        assertEquals("M 10 20 L 30 40 Z", steps("M 10 20 L 30 40 Z"))
        assertEquals("M 10 20 L 40 60 Z", steps("m 10 20 l 30 40 z"))
        assertEquals("M 10 20 L 50 20 L 50 5 L 45 5 L 45 15", steps("M10 20 H50 V5 h-5 v10"))
        assertEquals("M 10 10 C 1 2 3 4 5 6 C 6 8 8 10 10 12", steps("M10 10 C1 2 3 4 5 6 c1 2 3 4 5 6"))
        assertEquals("M 10 10 Q 1 2 3 4 Q 4 6 6 8", steps("M10 10 Q1 2 3 4 q1 2 3 4"))
    }

    @Test fun `S and T mirror the last curve of their kind and nothing else`() {
        assertEquals("M 0 0 C 0 10 10 10 10 0 C 10 -10 20 -10 20 0", steps("M0 0 C0 10 10 10 10 0 S20 -10 20 0"))
        assertEquals("M 0 0 C 0 10 10 10 10 0 C 10 -10 20 -10 20 0", steps("M0 0 C0 10 10 10 10 0 s10 -10 10 0"))
        assertEquals("M 0 0 L 10 0 C 10 0 20 -10 20 0", steps("M0 0 L10 0 S20 -10 20 0"))
        assertEquals("M 0 0 Q 5 10 10 0 Q 15 -10 20 0 Q 25 10 30 0", steps("M0 0 Q5 10 10 0 T20 0 t10 0"))
        assertEquals("M 0 0 C 0 10 10 10 10 0 Q 10 0 20 0", steps("M0 0 C0 10 10 10 10 0 T20 0"))
    }

    @Test fun `a command holds for all numbers that follow, and lines follow a move`() {
        assertEquals("M 0 0 L 10 0 L 10 10", steps("M0 0 10 0 10 10"))
        assertEquals("M 5 5 L 15 5 L 15 15", steps("m5 5 10 0 0 10"))
        assertEquals("M 0 0 L 1 0 L 3 0 L 6 0", steps("M0 0h1 2 3"))
        assertEquals("M 0 0 Q 1 1 2 0 Q 3 1 4 0", steps("M0 0Q1 1 2 0 3 1 4 0"))
    }

    @Test fun `closing goes back to the start of the part, also for what comes next`() {
        assertEquals("M 10 10 L 20 10 L 20 20 Z L 15 15", steps("M10 10h10v10zl5 5"))
        assertEquals("M 10 10 L 20 10 Z M 15 15 L 16 16", steps("M10 10h10z m5 5 l1 1"))
    }

    @Test fun `numbers need nothing between them where that is clear`() {
        assertEquals("M 1.5 0.5 L -0.5 -3", steps("M1.5.5L-.5-3"))
        assertEquals("M 1 2 L 300 0.04", steps("M1,2 L 3e2 , 4E-2"))
        assertEquals("M 1 2 L 3 4", steps(" \n M +1 2.\tL3,4 "))
    }

    @Test fun `a round arc stays on its circle and ends exactly where it should`() {
        for ((d, center) in mapOf(
            "M10 0 A10 10 0 0 1 0 10" to (0f to 0f),
            "M10 0 A10 10 0 1 0 0 10" to (0f to 0f),
            "M10 0 A10 10 0 0 0 0 10" to (10f to 10f),
            "M10 0 A10 10 0 1 1 0 10" to (10f to 10f),
            "M-10 0 a10 10 0 0 1 20 0" to (0f to 0f),
        )) {
            val curves = read(SvgPath.parse(d)).drop(1)
            assertTrue(d, curves.all { it.letter == 'C' })
            var from = read(SvgPath.parse(d)).first().points
            for (curve in curves) {
                val (x1, y1, x2, y2) = curve.points
                val (x, y) = curve.points.drop(4)
                for (t in listOf(0.25f, 0.5f, 0.75f, 1f)) {
                    fun at(a: Float, b: Float, c: Float, e: Float) = (1 - t) * (1 - t) * (1 - t) * a + 3 * (1 - t) * (1 - t) * t * b + 3 * (1 - t) * t * t * c + t * t * t * e
                    assertEquals(d, 10f, hypot(at(from[0], x1, x2, x) - center.first, at(from[1], y1, y2, y) - center.second), 0.02f)
                }
                from = listOf(x, y)
            }
        }
        assertEquals(listOf(0f, 10f), read(SvgPath.parse("M10 0 A10 10 0 0 1 0 10")).last().points.takeLast(2))
    }

    @Test fun `sweep decides on which side an arc runs`() {
        fun highest(d: String) = read(SvgPath.parse(d)).flatMap { it.points.chunked(2) }.minOf { it[1] }
        fun lowest(d: String) = read(SvgPath.parse(d)).flatMap { it.points.chunked(2) }.maxOf { it[1] }
        assertEquals("clockwise goes over the top", -10f, highest("M-10 0 A10 10 0 0 1 10 0"), 0.01f)
        assertEquals(0f, lowest("M-10 0 A10 10 0 0 1 10 0"), 0.01f)
        assertEquals(10f, lowest("M-10 0 A10 10 0 0 0 10 0"), 0.01f)
    }

    @Test fun `flags of an arc need nothing around them`() {
        assertArrayEquals(SvgPath.parse("M0 0 A5 5 0 0 1 10 0"), SvgPath.parse("M0 0a5 5 0 0110 0"), 0f)
        assertArrayEquals(SvgPath.parse("M0 0 A5 5 0 1 0 .5 3 5 5 0 0 1 9 9"), SvgPath.parse("M0,0A5,5,0,10.5,3,5,5,0,0,1,9,9"), 0f)
    }

    @Test fun `odd arcs do what SVG says`() {
        assertEquals("no radius is a line", "M 0 0 L 10 0", steps("M0 0 A0 5 0 0 1 10 0"))
        assertEquals("going nowhere draws nothing", "M 0 0 L 5 5", steps("M0 0 A5 5 0 1 1 0 0 L5 5"))
        assertArrayEquals("a radius that is too small grows", SvgPath.parse("M0 0 A5 5 0 0 1 10 0"), SvgPath.parse("M0 0 A1 1 0 0 1 10 0"), 1e-4f)
        assertArrayEquals("a negative one counts as positive", SvgPath.parse("M0 0 A5 5 0 0 1 10 0"), SvgPath.parse("M0 0 A-5 -5 0 0 1 10 0"), 0f)
        val turned = read(SvgPath.parse("M0 0 A20 5 90 0 1 10 0")).flatMap { it.points.chunked(2) }.minOf { it[1] }
        assertEquals("turned by 90 degrees it is taller than wide", -20f, turned, 0.01f)
    }

    @Test fun `paths with the same commands can morph, however far their arcs turn`() {
        fun commands(d: String) = read(SvgPath.parse(d)).map { it.letter }
        assertEquals(commands("M0 0 Q 5 10 10 0 Z"), commands("m1 1 q 5 -10 10 0 z"))
        assertEquals(commands("M0 0 L 10 0 L 10 10"), commands("M0 0 H 10 V 30"))
        assertEquals(commands("M10 0 A10 10 0 0 1 0 10"), commands("M10 0 A10 10 0 1 1 0 -10"))
        assertEquals(commands("M10 0 A10 10 0 0 1 9 1"), commands("M10 0 A10 10 0 1 1 9 -1"))
    }

    @Test fun `mistakes are explained`() {
        assertEquals("The path is empty", failure(""))
        assertEquals("The path is empty", failure(" , "))
        assertEquals("A path has to start with M", failure("L 10 10"))
        assertEquals("A path has to start with M", failure("10 10"))
        assertEquals("A path has no command \"X\"", failure("M0 0 X 5"))
        assertEquals("The path needs a number at \"L 5 5\"", failure("M 10 L 5 5"))
        assertEquals("The path needs a number at \"\"", failure("M0 0 C 1 2 3 4 5"))
        assertEquals("a formula does not belong here", "The path needs a number at \"t * 2 0\"", failure("M0 0 L t * 2 0"))
        assertEquals("An arc in the path needs 0 or 1 for its flags", failure("M0 0 A5 5 0 2 1 10 0"))
    }

    @Test fun `enormous numbers stay numbers`() {
        read(SvgPath.parse("M1e30 -1e30 A1e30 1e30 0 0 1 9e99 4 S 1e38 1e38 -1e38 -1e38 T 1e38 1e38 t 1e38 1e38 l1e38 1e38 l1e38 1e38"))
        read(SvgPath.parse("M0 0 A1e-30 1e30 0 0 1 1e-20 1e-20 A1e-40 1e-40 5 1 1 3 3"))
    }

    @Test fun `a smooth line passes through all points without swinging past them`() {
        val points = listOf(0f to 5f, 10f to 0f, 20f to 0f, 30f to 9f, 40f to 2f)
        val curves = read(PathBuilder().apply { smooth(points) }.build())
        assertEquals(points.map { listOf(it.first, it.second) }, curves.map { it.points.takeLast(2) })
        curves.drop(1).forEachIndexed { i, curve ->
            val range = minOf(points[i].second, points[i + 1].second)..maxOf(points[i].second, points[i + 1].second)
            assertTrue(curve.points.chunked(2).all { (_, y) -> y in range })
        }
    }
}
