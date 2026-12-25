package dev.tessera.core.motion

import androidx.compose.remote.core.VariableProvider
import androidx.compose.remote.core.operations.ClickArea
import androidx.compose.remote.core.operations.PathData
import androidx.compose.remote.core.operations.Theme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.random.Random

class MotionPainterTest {
    private val circle = """{ "type": "circle", "cx": 10, "cy": 10, "r": 5, "fill": "#FFFFFF" }"""
    private val counter = """"cups": { "type": "counter", "goal": 8 }"""

    private fun widget(vararg shapes: String, more: String = "", size: String = "[200, 100]") = """{ "size": $size, $more "draw": [ ${shapes.joinToString(",\n")} ] }"""

    private fun data(vararg sources: Pair<String, String>): Map<String, JsonElement> = sources.associate { (name, json) -> name to Json.parseToJsonElement(json) }

    private fun paint(json: String, data: Map<String, JsonElement> = emptyMap(), still: Double? = null, hours24: Boolean = true): Drawing {
        val motion = Drawings.parse(json)
        return MotionPainter(motion, Drawings.stage(motion, data, hours24 = hours24, still = still)).paint()
    }

    private fun document(json: String, data: Map<String, JsonElement> = emptyMap(), still: Double? = null, hours24: Boolean = true): Document {
        val drawing = paint(json, data, still, hours24)
        assertEquals(emptyList<Problem>(), drawing.problems)
        return Document(drawing.bytes)
    }

    private fun text(text: String, data: Map<String, JsonElement> = emptyMap(), more: String = "") =
        document(widget("""{ "type": "text", "text": "$text", "x": 5, "y": 50 }""", more = more), data).texts

    private fun problems(vararg shapes: String, more: String = "") = paint(widget(*shapes, more = more)).also { Document(it.bytes) }.problems

    // Real drawings

    @Test fun `every drawing paints with sample data`() {
        for (name in Drawings.FIXTURES) {
            val drawing = Drawings.paint(Drawings.fixture(name))
            assertEquals(name, emptyList<Problem>(), drawing.problems)
            assertEquals(name, emptySet<String>(), drawing.missing)
            assertTrue(name, Document(drawing.bytes).operations.size > 100)
        }
    }

    @Test fun `every drawing paints before anything has arrived, and as a picture that stands still`() {
        for (name in Drawings.FIXTURES) {
            val motion = Drawings.parse(Drawings.fixture(name))
            for (stage in listOf(Drawings.stage(motion, emptyMap()), Drawings.stage(motion, still = 2.5))) {
                val drawing = MotionPainter(motion, stage).paint()
                assertEquals(name, emptyList<Problem>(), drawing.problems)
                Document(drawing.bytes)
            }
        }
    }

    @Test fun `a picture that stands still has nothing for the player to work out`() {
        for (name in Drawings.FIXTURES) {
            val motion = Drawings.parse(Drawings.fixture(name))
            val document = Document(MotionPainter(motion, Drawings.stage(motion, still = 2.5)).paint().bytes)
            assertEquals(name, emptyList<String>(), document.lines.filter { it.startsWith("FloatExpression") })
        }
    }

    @Test fun `a widget of another shape shows more of the canvas and nothing is stretched`() {
        val motion = Drawings.parse(widget("""{ "type": "rect", "x": "left", "y": "top", "width": "right - left", "height": "bottom - top", "fill": "#FFFFFF" }"""))
        val wide = MotionPainter(motion, Stage(400f, 100f, Drawings.NOW, Locale.UK, Drawings.RULER)).paint()
        assertEquals(listOf("DrawRect -100.0 0.0 300.0 100.0"), Document(wide.bytes).drawn("DrawRect"))
        val tall = MotionPainter(motion, Stage(100f, 100f, Drawings.NOW, Locale.UK, Drawings.RULER)).paint()
        assertEquals(listOf("DrawRect 0.0 -50.0 200.0 150.0"), Document(tall.bytes).drawn("DrawRect"))
    }

    // Mistakes

    @Test fun `a mistake in one shape is reported with its place and does not stop the others`() {
        val wrong = mapOf(
            """{ "type": "circle", "r": 5, "fill": "#GG0000" }""" to "draw[1].fill",
            """{ "type": "circle", "r": 5, "fill": { "linear": [0, 0, 1], "colors": ["#FFFFFF", "#000000"] } }""" to "draw[1].fill",
            """{ "type": "circle", "r": 5, "fill": { "linear": [0, 0, 1, 1], "colors": ["#FFFFFF"] } }""" to "draw[1].fill",
            """{ "type": "circle", "r": 5, "fill": { "linear": [0, 0, 1, 1], "colors": ["#FFFFFF", "#000000"], "angle": 3 } }""" to "draw[1].fill",
            """{ "type": "circle", "r": 5, "stroke": { "mix": ["#FFFFFF"], "by": 1 } }""" to "draw[1].stroke",
            """{ "type": "circle", "fill": "#FFFFFF" }""" to "draw[1]",
            """{ "type": "circle", "r": "5 +", "fill": "#FFFFFF" }""" to "draw[1]",
            """{ "type": "circle", "r": 5 }""" to "draw[1]",
            """{ "type": "circle", "r": 5, "fill": "#FFFFFF", "colour": 3 }""" to "draw[1]",
            """{ "type": "star" }""" to "draw[1]",
            """{ "r": 5 }""" to "draw[1]",
            """"circle"""" to "draw[1]",
            """{ "type": "path", "d": "M 0 0 L", "translate": [5, 5], "fill": "#FFFFFF" }""" to "draw[1]",
            """{ "type": "circle", "r": 5, "fill": "#FFFFFF", "translate": [5, 5], "rotate": [1, 2] }""" to "draw[1]",
            """{ "type": "circle", "r": 5, "fill": "#FFFFFF", "translate": [5, 5], "clip": "M 0" }""" to "draw[1]",
            """{ "type": "wave", "y": 50, "speed": "fast", "fill": "#FFFFFF" }""" to "draw[1]",
            """{ "type": "wave", "y": "deep", "x": 10, "width": 20, "fill": "#FFFFFF" }""" to "draw[1]",
            """{ "type": "text", "text": "{foo}" }""" to "draw[1]",
            """{ "type": "text", "text": "{3|0.0.0}" }""" to "draw[1]",
            """{ "type": "group", "scale": 2, "draw": [ $circle, { "type": "group", "rotate": 5, "draw": [ { "type": "rect" } ] } ] }""" to "draw[1].draw[1].draw[0]",
            """{ "type": "group", "translate": [1, 1] }""" to "draw[1]",
            """{ "type": "repeat", "count": 3, "draw": [ { "type": "circle", "r": "j", "fill": "#FFFFFF" } ] }""" to "draw[1].draw[0]",
            """{ "type": "repeat", "count": "t", "draw": [ $circle ] }""" to "draw[1]",
        )
        for ((shape, place) in wrong) {
            val drawing = paint(widget(circle, shape, """{ "type": "rect", "width": 7, "height": 7, "fill": "#FFFFFF" }"""))
            assertEquals("$shape: ${drawing.problems}", listOf(place), drawing.problems.map { it.where })
            val document = Document(drawing.bytes)
            assertTrue(shape, document.drawn("DrawCircle").contains("DrawCircle 10.0 10.0 5.0"))
            assertEquals(shape, listOf("DrawRect 0.0 0.0 7.0 7.0"), document.drawn("DrawRect"))
        }
    }

    @Test fun `a mistake in the fill still leaves the stroke`() {
        val drawing = paint(widget("""{ "type": "circle", "cx": 1, "cy": 2, "r": 3, "fill": "blueish", "stroke": "#FFFFFF" }"""))
        assertEquals(listOf("draw[0].fill"), drawing.problems.map { it.where })
        assertEquals(1, Document(drawing.bytes).drawn("DrawCircle").size)
    }

    @Test fun `mistakes outside of the shapes have a place too`() {
        fun places(more: String) = problems(circle, more = more).map { it.where }
        assertEquals(listOf("let.b"), places(""""let": { "a": "1", "b": "a +", "c": "a * 2" },"""))
        assertEquals(listOf("let"), places(""""let": ["a"],"""))
        assertEquals(listOf("background"), places(""""background": "sky","""))
        assertEquals(listOf("background"), places(""""background": { "linear": [0, 0, 0, 9], "colors": ["#112233", "#445566"], "angle": 1 },"""))
        assertEquals(listOf(""), places(""""foreground": "#FFFFFF","""))
        assertEquals(listOf("draw"), paint("""{ "size": [100, 100] }""").problems.map { it.where })
    }

    @Test fun `messages say what was wrong and what is possible`() {
        fun message(shape: String) = problems(shape).single().message
        assertEquals("In \"cx\": There is no value called \"foo\"", message("""{ "type": "circle", "r": 5, "cx": "foo * 2", "fill": "#FFFFFF" }"""))
        assertEquals("\"r\" is missing", message("""{ "type": "circle", "fill": "#FFFFFF" }"""))
        assertTrue("circle" in message("""{ "type": "star" }"""))
        assertTrue("maxWidth" in message("""{ "type": "text", "text": "a", "max-width": 5 }"""))
        assertEquals("In \"count\": This number cannot change with time", message("""{ "type": "repeat", "count": "t", "draw": [] }"""))
    }

    @Test fun `a file that is no drawing is refused with a reason`() {
        fun message(json: String) = (Motion.parse(json) as Parsed.Wrong).problems.single().toString()
        assertEquals("This is not a JSON object", message("[1]"))
        assertTrue(message("""{ "size": [100 100"""), "This is not valid JSON" in message("""{ "size": [100 100"""))
        assertEquals("size: Expected [width, height], such as [360, 170]", message("""{ "draw": [] }"""))
        assertEquals("size: Expected [width, height], such as [360, 170]", message("""{ "size": [1e9, 5] }"""))
        assertEquals("data: Expected an object with a name for each source", message("""{ "size": [100, 100], "data": [] }"""))
        assertTrue(message("""{ "size": [100, 100], "data": { "x": { "type": "stocks" } } }""").startsWith("data.x: "))
        assertTrue(message("""{ "size": [100, 100], "data": { "x": { "type": "rest" } } }""").startsWith("data.x: Field 'url' is required"))
    }

    @Test fun `small slips in the JSON are forgiven`() {
        val drawing = paint("""{ "size": [100, 100], /* a dot */ "draw": [ $circle, ], }""")
        assertEquals(emptyList<Problem>(), drawing.problems)
        assertEquals(1, Document(drawing.bytes).drawn("DrawCircle").size)
    }

    // Data

    @Test fun `wrong paths into the data are listed, but not what someone asked about`() {
        val more = """"data": { "w": { "type": "weather", "place": "Pune" }, $counter },"""
        val shapes = arrayOf(
            """{ "type": "text", "text": "{w.now.temperature|0} {cups.value}" }""",
            """{ "type": "circle", "r": "w.days[0].hihg", "fill": "#FFFFFF" }""",
            """{ "type": "circle", "r": 5, "if": "has(w.now.storm) && has(w.alerts[0].title)", "fill": "#FFFFFF" }""",
        )
        val motion = Drawings.parse(widget(*shapes, more = more))
        val drawing = MotionPainter(motion, Drawings.stage(motion)).paint()
        assertEquals(setOf("w.now.temperature", "w.days[0].hihg"), drawing.missing)
        assertEquals("the names of the drawing itself are fine", emptyList<Problem>(), drawing.problems)
    }

    @Test fun `text shows a dash for what has not arrived, and numbers count as 0`() {
        val more = """"data": { "w": { "type": "weather", "place": "Pune" } },"""
        assertEquals(listOf("–° in –"), text("{w.now.temp|0}° in {w.place}", more = more))
        assertEquals(listOf("– and –"), text("{w.now.temp * 1.8 + 32|0.0} and {w.today.sunset|HH:mm}", more = more))
        assertEquals(listOf("–"), text("{until(w.today.sunset) / 60|0}", more = more))
        assertEquals(listOf("none"), text("{has(w.place) ? w.place : 'none'}", more = more))
        val document = document(widget("""{ "type": "circle", "r": "20 - w.now.temp", "fill": "#FFFFFF" }""", more = more))
        assertEquals(listOf("DrawCircle 0.0 0.0 20.0"), document.drawn("DrawCircle"))
        assertEquals(listOf("22° in Pune"), text("{w.now.temp|0}° in {w.place}", data("w" to """{"place":"Pune","now":{"temp":21.7}}"""), more))
    }

    @Test fun `a source may have the name of something that is built in`() {
        val more = """"data": { "day": { "type": "counter", "goal": 8 } },"""
        assertEquals(listOf("5 of 8"), text("{day.value} of {day.goal}", data("day" to """{"value":5,"goal":8}"""), more))
    }

    @Test fun `a counter glides to its new value, and stands still when nothing has changed`() {
        val motion = Drawings.parse(widget("""{ "type": "circle", "r": "cups_shown * 2", "fill": "#FFFFFF" }""", more = """"data": { $counter },"""))
        fun circle(before: Map<String, Double>, entering: Boolean) = Document(
            MotionPainter(motion, Stage(200f, 100f, Drawings.NOW, Locale.UK, Drawings.RULER, data("cups" to """{"value":3}"""), before = before, entering = entering)).paint().bytes,
        ).drawn("DrawCircle").single()
        assertEquals("DrawCircle 0.0 0.0 6.0", circle(emptyMap(), entering = false))
        assertEquals("DrawCircle 0.0 0.0 6.0", circle(mapOf("cups" to 3.0), entering = false))
        assertNotEquals("DrawCircle 0.0 0.0 6.0", circle(mapOf("cups" to 2.0), entering = false))
        assertNotEquals("DrawCircle 0.0 0.0 6.0", circle(emptyMap(), entering = true))
    }

    // Shapes

    @Test fun `if leaves a shape out, and one that changes with time only hides it`() {
        val more = """"data": { "w": { "type": "weather", "place": "Pune" } },"""
        fun circles(condition: String) = document(widget("""{ "type": "circle", "r": 5, "fill": "#FFFFFF", "if": $condition }""", more = more), data("w" to """{"now":{"sky":"rain"}}"""))
            .drawn("DrawCircle").size
        assertEquals(1, circles("1"))
        assertEquals(1, circles("true"))
        assertEquals(0, circles("0"))
        assertEquals(0, circles("\"-1\""))
        assertEquals(1, circles("\"w.now.sky == 'rain' || w.now.sky == 'drizzle'\""))
        assertEquals(0, circles("\"w.now.sky == 'snow'\""))
        assertEquals(0, circles("\"w.now.gust\""))
        val hidden = document(widget("""{ "type": "circle", "r": 5, "fill": "#FFFFFF", "if": "t % 2 > 1" }"""))
        assertEquals("everything inside a condition of the player stands still, so there must be none", emptyList<String>(), hidden.lines.filter { "Conditional" in it })
        assertEquals(1, hidden.drawn("DrawCircle").size)
    }

    @Test fun `repeats count from 0, or go through a list`() {
        fun circles(repeat: String, data: Map<String, JsonElement> = emptyMap(), more: String = "") =
            document(widget("""{ "type": "repeat", $repeat }""", more = more), data).drawn("DrawCircle").map { it.removePrefix("DrawCircle ") }
        assertEquals(listOf("0.0 0.0 1.0", "10.0 0.0 1.0", "20.0 0.0 1.0"), circles(""""count": 3, "draw": [{ "type": "circle", "cx": "i * 10", "r": 1, "fill": "#FFFFFF" }]"""))
        val more = """"data": { "r": { "type": "rest", "url": "https://a.example" } },"""
        val rows = data("r" to """{"rows":[{"n":4},{"n":5},{"n":6}]}""")
        val draw = """"draw": [{ "type": "circle", "cx": "i", "r": "row.n", "fill": "#FFFFFF" }]"""
        assertEquals(listOf("0.0 0.0 4.0", "1.0 0.0 5.0", "2.0 0.0 6.0"), circles(""""over": "r.rows", "as": "row", $draw""", rows, more))
        assertEquals("no more than there are", 3, circles(""""over": "r.rows", "as": "row", "count": 9, $draw""", rows, more).size)
        assertEquals(2, circles(""""over": "r.rows", "as": "row", "count": 2, $draw""", rows, more).size)
        assertEquals("nothing has arrived yet", 0, circles(""""over": "r.rows", "as": "row", $draw""", emptyMap(), more).size)
        assertEquals(
            listOf("0.0 0.0 1.0", "0.0 1.0 1.0", "1.0 0.0 1.0", "1.0 1.0 1.0"),
            circles(""""count": 2, "as": "a", "draw": [{ "type": "repeat", "count": 2, "draw": [{ "type": "circle", "cx": "a", "cy": "i", "r": 1, "fill": "#FFFFFF" }] }]"""),
        )
    }

    @Test fun `a path only morphs into one that the player can match with it`() {
        fun problem(to: String) = problems("""{ "type": "path", "d": "M 0 0 L 10 0 Q 5 5 0 0", "to": "$to", "by": "pulse(t)", "fill": "#FFFFFF" }""").map { it.message }
        assertEquals(emptyList<String>(), problem("M 1 1 L 10 5 Q 5 9 0 0"))
        val mistake = listOf("\"to\" needs the same commands in the same order as \"d\"")
        assertEquals("the whole widget would show an error", mistake, problem("M 0 0 L 10 0 Q 5 5 0 0 L 9 9"))
        assertEquals(mistake, problem("M 0 0 Q 5 5 0 0 L 10 0"))
        assertEquals(mistake, problem("M 0 0"))
    }

    @Test fun `numbers in paths, colours and taps do not follow the language of the phone`() {
        val motion = Drawings.parse(
            widget(
                """{ "type": "path", "d": "M {half} 0 L 20 {half * 3} Z", "fill": "rgba(255, 0, 0, {half})" }""",
                """{ "type": "text", "text": "{half}", "x": 5, "y": 50, "fill": "#FFFFFF" }""",
                more = """"data": { $counter }, "let": { "half": "1 / 2" }, "taps": [ { "do": "add:cups:{half}", "label": "Add {half}" } ],""",
            ),
        )
        fun paint(locale: Locale) = Drawings.stage(motion, emptyMap()).let {
            MotionPainter(motion, Stage(it.width, it.height, it.now, locale, it.ruler)).paint()
        }
        val german = paint(Locale.GERMANY)
        assertEquals(emptyList<Problem>(), german.problems)
        assertEquals(listOf("0,5"), Document(german.bytes).texts)
        assertEquals(listOf(Tap.Add("cups", 0.5)), german.taps.flatMap { it.taps })
        assertEquals("Add 0,5", german.taps.single().label)
        fun shapes(drawing: Drawing) = Document(drawing.bytes).lines.filter { it.startsWith("PathData") || it.startsWith("PaintData") || it.startsWith("PaintValues") }
        assertTrue(shapes(german).isNotEmpty())
        assertEquals(shapes(paint(Locale.UK)), shapes(german))
    }

    @Test fun `text becomes smaller, wraps and ends in dots`() {
        fun lines(more: String) = document(widget("""{ "type": "text", "text": "A quiet week for the weather", "size": 20, $more }""")).texts
        assertEquals(listOf("A quiet week for the weather"), lines(""""x": 5"""))
        assertEquals(listOf("A quiet week", "for the weather"), lines(""""maxWidth": 170, "lines": 2"""))
        assertEquals(listOf("A quiet we…"), lines(""""maxWidth": 90"""))
    }

    @Test fun `text of any language can stand in the middle or at the end`() {
        fun start(anchor: String) = document(widget("""{ "type": "text", "text": "Hello", "x": 100, "y": 50, "size": 20, "anchor": "$anchor" }"""))
            .lines.single { it.startsWith("DrawTextRun") }.substringAfterLast(", -1, ").substringBefore(',').toFloat()
        assertEquals(100f, start("start"), 0.01f)
        assertEquals("the word is 55 wide", 72.5f, start("middle"), 0.01f)
        assertEquals(45f, start("end"), 0.01f)
    }

    // Time

    @Test fun `the clock follows the phone and nothing else`() {
        fun still(text: String, hours24: Boolean, let: String = "") =
            document(widget("""{ "type": "text", "text": "$text" }""", more = let), still = 0.0, hours24 = hours24).texts.single()
        assertEquals("15:07", still("{time}", hours24 = true))
        assertEquals("3:07", still("{time}", hours24 = false))
        assertEquals("15:07:30", still("{clock('HH:mm:ss')}", hours24 = false))
        assertEquals("Thursday 4 March", still("{date('EEEE d MMMM')}", hours24 = true))

        val clock = """{ "type": "text", "text": "{time}" }"""
        val plain = document(widget(clock)).operations.size
        val own = document(widget(clock, more = """"let": { "hour": "5", "minute": "7", "minutes": "9" },"""))
        assertEquals("a drawing may call something else hour", plain, own.operations.size)
        assertEquals("the hour, a colon and the minute", 2, own.lines.count { it.startsWith("TextFromFloat") })
    }

    @Test fun `a clock with a weekday shows the weekday and not its pattern`() {
        val document = document(widget("""{ "type": "text", "text": "{clock('EEE HH:mm')}" }"""))
        assertTrue("${document.lines}", document.lines.any { it.endsWith("= \"Thu \"") })
    }

    @Test fun `text can change with time as long as it is made of numbers`() {
        val document = document(widget("""{ "type": "text", "text": "{t % 60|0.0} s, {floor(t)|00}" }"""))
        val numbers = document.lines.filter { it.startsWith("TextFromFloat") }
        assertEquals(2, numbers.size)
        assertTrue("one decimal", " 9.1 " in numbers[0])
        assertTrue("two digits", " 2.0 " in numbers[1])
        assertEquals(1, problems("""{ "type": "text", "text": "{t > 5 ? 'late' : 'early'}" }""").size)
    }

    @Test fun `the days until a date are counted here and by the player`() {
        assertEquals(listOf("10"), document(widget("""{ "type": "text", "text": "{ceil(until('2027-03-14') / 86400)}" }"""), still = 0.0).texts)
        assertEquals("a date that has passed stays at 0", listOf("0"), text("{until('2020-01-01')}"))
        assertTrue(document(widget("""{ "type": "text", "text": "{ceil(until('2027-03-14') / 86400)}" }""")).lines.any { it.startsWith("TimeAttribute") || "TIME_FROM_NOW" in it })
        assertEquals("the other way round", listOf("5"), document(widget("""{ "type": "text", "text": "{floor(since('2027-02-27') / 86400)}" }"""), still = 0.0).texts)
        assertEquals("what is still to come has not begun", listOf("0"), text("{since('2099-01-01')}"))
        assertTrue(document(widget("""{ "type": "text", "text": "{floor(since('2027-02-27') / 86400)}" }""")).lines.any { it.startsWith("TimeAttribute") || "TIME_FROM_NOW" in it })
        assertEquals("nobody lives that long", emptyList<Problem>(), problems("""{ "type": "text", "text": "{until('+999999999-01-01')|0}" }"""))
    }

    // Clocks that the phone shows on top of pictures

    private fun apart(shape: String, hours24: Boolean = true, size: String = "[200, 100]", width: Float = 200f, height: Float = 100f, more: String = ""): Drawing {
        val motion = Drawings.parse(widget(shape, size = size, more = more))
        val stage = Stage(width, height, Drawings.NOW, Locale.UK, Drawings.RULER, hours24 = hours24, clocksApart = true)
        return MotionPainter(motion, stage).paint().also { assertEquals(emptyList<Problem>(), it.problems) }
    }

    private fun Drawing.draws(): Int = Document(bytes).lines.count { it.startsWith("DrawText") }

    @Test fun `a clock on its own is left out of the drawing and listed`() {
        val shape = """{ "type": "text", "text": "{time}", "x": 100, "y": 60, "size": 40, "weight": 700, "font": "serif", "anchor": "middle", "fill": "#FF8800", "opacity": 0.5 }"""
        val drawing = apart(shape)
        assertEquals(0, drawing.draws())
        val clock = ClockText("HH:mm", 100f, 60f, ClockText.Anchor.MIDDLE, 40f, 700, Font.SERIF, 0x7FFF8800)
        assertEquals(listOf(clock), drawing.clocks)
        assertEquals(listOf(clock.copy(pattern = "h:mm")), apart(shape, hours24 = false).clocks)
        val motion = Drawings.parse(widget(shape))
        val together = MotionPainter(motion, Drawings.stage(motion)).paint()
        assertEquals("only where that is asked for", emptyList<ClockText>(), together.clocks)
        assertEquals(1, together.draws())
    }

    @Test fun `words around a clock become part of its pattern`() {
        fun pattern(text: String) = apart("""{ "type": "text", "text": "$text", "fill": "#FFFFFF" }""").clocks.single().pattern
        assertEquals("'It is 'HH:mm' now'", pattern("It is {clock('HH:mm')} now"))
        assertEquals("'It''s 'h:mm a", pattern("It's {clock('h:mm a')}"))
        assertEquals("'Thu, 'HH:mm", pattern("{date('EEE')}, {time}"))
        assertEquals("nothing is not an apostrophe", "HH:mm", pattern("{lower('')}{time}"))
    }

    @Test fun `every anchor and place is kept, in the size of the widget`() {
        fun clock(more: String) = apart("""{ "type": "text", "text": "{time}", "x": 100, "y": 50, "size": 20, $more "fill": "#FFFFFF" }""", width = 400f, height = 300f).clocks.single()
        assertEquals("twice as wide, and in the middle of what is higher", listOf(200f, 150f, 40f), clock("").let { listOf(it.x, it.baseline, it.size) })
        assertEquals(ClockText.Anchor.START, clock("").anchor)
        assertEquals(ClockText.Anchor.END, clock(""""anchor": "end",""").anchor)
        assertTrue("the baseline is below the top", clock(""""valign": "top",""").baseline > clock(""""valign": "middle",""").baseline)
    }

    @Test fun `a clock moves with the groups around it`() {
        val clock = """{ "type": "text", "text": "{time}", "x": 10, "y": 20, "translate": [1, 2], "fill": "#FFFFFF" }"""
        fun place(translate: String) = apart("""{ "type": "group", "translate": $translate, "draw": [ $circle, $clock ] }""").clocks.map { it.x to it.baseline }
        assertEquals(listOf(61f to 52f), place("[50, 30]"))
        assertEquals("one that floats is where it floats around", listOf(61f to 52f), place("[50, \"30 + sin(t * pi) * 6\"]"))
        assertEquals("and with a name for it", listOf(11f to 22f), place("[\"sin(t * pi) * 4\", \"cos(t * 0) - 1\"]"))
        val after = apart("""{ "type": "group", "draw": [ { "type": "group", "translate": [50, 30], "draw": [ $circle ] }, $clock ] }""")
        assertEquals("a group that is over does not count", listOf(11f to 22f), after.clocks.map { it.x to it.baseline })
    }

    @Test fun `a clock that moves a little stands still in the middle, at its size and brightness of now`() {
        val drawing = apart(
            """{ "type": "group", "translate": ["10 + drift", 0], "scale": "0.5 + enter / 2", "opacity": "1 - night * 0.5", "draw": [
                { "type": "text", "text": "{time}", "x": 100, "y": 50, "size": "20 + sin(t * pi)", "scale": 2, "pivot": [100, 50], "opacity": "0.8 + 0.2 * drift / 4", "fill": { "mix": ["#000000", "#FFFFFF"], "by": "night" } }
            ] }""",
            more = """"let": { "drift": "sin(t * pi / 2) * 4", "night": "hour >= 0 ? 1 : 0" },""",
        )
        assertEquals(0, drawing.draws())
        val clock = drawing.clocks.single()
        assertEquals(110f, clock.x, 0.01f)
        assertEquals(50f, clock.baseline, 0.01f)
        assertEquals(40f, clock.size, 0.01f)
        assertEquals("%08X".format(0x66FFFFFF), "%08X".format(clock.color))
    }

    @Test fun `a clock that is turned, stretched, cut off or hidden at times stays in the drawing`() {
        val clock = """{ "type": "text", "text": "{time}", "fill": "#FFFFFF" }"""
        val drawn = listOf(
            """{ "type": "group", "rotate": 10, "draw": [ $clock ] }""",
            """{ "type": "group", "scale": [2, 1], "draw": [ { "type": "group", "translate": [5, 5], "draw": [ $clock ] } ] }""",
            """{ "type": "group", "clip": "M 0 0 H 50 V 50 Z", "draw": [ $clock ] }""",
            """{ "type": "text", "text": "{time}", "rotate": 5, "fill": "#FFFFFF" }""",
            """{ "type": "text", "text": "{time}", "opacity": "pulse(t)", "fill": "#FFFFFF" }""",
            """{ "type": "text", "text": "{time} {floor(t)}", "fill": "#FFFFFF" }""",
        )
        for (shape in drawn) {
            val drawing = apart(shape)
            assertEquals(shape, emptyList<ClockText>(), drawing.clocks)
            assertEquals(shape, 1, drawing.draws())
        }
        assertEquals("the next one is not", 1, apart("""{ "type": "group", "draw": [ ${drawn[0]}, $clock ] }""").clocks.size)
    }

    @Test fun `a clock has one colour, taken from the middle of a gradient`() {
        fun color(fill: String) = "%08X".format(apart("""{ "type": "text", "text": "{time}", "fill": $fill }""").clocks.single().color)
        assertEquals("FF7F7F7F", color("""{ "linear": [0, 0, 0, 9], "colors": ["#000000", "#FFFFFF"] }"""))
        assertEquals("FF7F7F7F", color("""{ "mix": ["#000000", "#FFFFFF"], "by": "pulse(t)" }"""))
        val motion = Drawings.parse(widget("""{ "type": "text", "text": "{time}", "fill": { "colors": [] } }"""))
        val drawing = MotionPainter(motion, Drawings.stage(motion, clocksApart = true)).paint()
        assertEquals("draw[0]", drawing.problems.single().where.removeSuffix(".fill"))
    }

    // Taps

    private fun taps(vararg taps: String) = paint(widget(circle, more = """"data": { $counter, "steps": { "type": "steps" } }, "name": "Water", "taps": [ ${taps.joinToString()} ],"""))

    @Test fun `a tap without an area is the whole widget`() {
        assertEquals(listOf(TapArea(0f, 0f, 1f, 1f, listOf(Tap.Add("cups", 1.0)), "Add a glass")), taps("""{ "do": "add:cups", "label": "Add a glass" }""").taps)
    }

    @Test fun `every kind of tap is understood`() {
        val drawing = taps("""{ "do": "add:cups:-1" }""", """{ "do": "add:cups:0.25" }""", """{ "do": "reset:cups" }""", """{ "do": "refresh" }""", """{ "do": "https://example.com/a?b=c:d" }""")
        assertEquals(listOf(Tap.Add("cups", -1.0), Tap.Add("cups", 0.25), Tap.Reset("cups"), Tap.Refresh, Tap.Open("https://example.com/a?b=c:d")), drawing.taps.flatMap { it.taps })
        assertEquals("the name of the widget stands in for a label", "Water", drawing.taps.first().label)
        assertEquals("the phone handles them, not the player", 0, Document(drawing.bytes).lines.count { it.startsWith("CLICK_AREA") })
    }

    @Test fun `an area is a fraction of the widget, also when that has another shape than the canvas`() {
        val motion = Drawings.parse(widget(circle, more = """"taps": [{ "area": [100, 0, 100, 50], "do": "refresh" }, { "area": [-90, 0, 5000, 10], "do": "refresh" }],"""))
        val drawing = MotionPainter(motion, Stage(400f, 100f, Drawings.NOW, Locale.UK, Drawings.RULER)).paint()
        val (first, second) = drawing.taps
        assertEquals("100 units stand empty on both sides", listOf(0.5f, 0f, 0.75f, 0.5f), listOf(first.left, first.top, first.right, first.bottom))
        assertEquals("it ends at the edge", listOf(0.025f, 1f), listOf(second.left, second.right))
    }

    @Test fun `a tap that cannot work is reported and the others stay`() {
        val wrong = mapOf(
            """{ "do": "add:glasses" }""" to "There is no counter called \"glasses\"",
            """{ "do": "add:steps" }""" to "There is no counter called \"steps\"",
            """{ "do": "reset:x" }""" to "There is no counter called \"x\"",
            """{ "do": "add:cups:many" }""" to "does not say how much",
            """{ "do": "add:cups:0" }""" to "does not say how much",
            """{ "do": "http://example.com" }""" to "https://",
            """{ "do": "javascript:alert(1)" }""" to "https://",
            """{ "do": "intent://x" }""" to "https://",
            """{ "label": "Nothing" }""" to "\"do\" is missing",
            """{ "do": "refresh", "area": [1, 2, 3] }""" to "[x, y, width, height]",
            """{ "do": "refresh", "area": ["t", 2, 3, 4] }""" to "cannot change with time",
            """"refresh"""" to "Expected an object",
        )
        for ((tap, message) in wrong) {
            val drawing = taps(tap, """{ "do": "refresh" }""")
            assertEquals(tap, listOf(Tap.Refresh), drawing.taps.flatMap { it.taps })
            assertEquals(tap, "taps[0]", drawing.problems.single().where)
            assertTrue(drawing.problems.single().message, message in drawing.problems.single().message)
        }
        assertEquals(listOf(Problem("taps", "Expected a list of taps")), problems(circle, more = """"taps": { "do": "refresh" },"""))
    }

    // Hostile input

    private fun survives(json: String, data: Map<String, JsonElement> = emptyMap()): List<String> {
        val start = System.nanoTime()
        val problems = when (val parsed = Motion.parse(json)) {
            is Parsed.Wrong -> parsed.problems
            is Parsed.Right -> MotionPainter(parsed.motion, Drawings.stage(parsed.motion, data)).paint().let { drawing ->
                if (drawing.bytes.size < 1_000_000) Document(drawing.bytes)
                drawing.problems
            }
        }
        val seconds = (System.nanoTime() - start) / 1e9
        assertTrue("$seconds seconds for ${json.take(100)}", seconds < 2)
        return problems.map { it.message }
    }

    @Test fun `thousands of groups in groups`() {
        fun nested(levels: Int, attributes: String = "") = widget("""{ "type": "group", $attributes "draw": [ """.repeat(levels) + circle + " ] }".repeat(levels))
        assertEquals(listOf("There are too many groups inside groups"), survives(nested(4000)))
        assertEquals(emptyList<String>(), survives(nested(40, """"rotate": "sin(t)", "opacity": "pulse(t)",""")))
        assertEquals(listOf("There are too many groups inside groups"), survives("""{ "size": [100, 100], "draw": """ + "[".repeat(150_000)))
    }

    @Test fun `repeats without end`() {
        assertTrue("shapes" in survives(widget("""{ "type": "repeat", "count": 1e9, "draw": [ { "type": "repeat", "count": 1e9, "draw": [ $circle ] } ] }""")).single())
        val deep = """{ "type": "repeat", "count": 1e9, "draw": [ """.repeat(30) + circle + " ] }".repeat(30)
        assertTrue("shapes" in survives(widget(deep)).single())
        assertEquals(listOf("There are more than 700 shapes. Use fewer, or smaller repeats"), survives(widget(*Array(2000) { circle })))
        survives(widget("""{ "type": "repeat", "count": -5, "draw": [ $circle ] }""", """{ "type": "repeat", "count": "0 / 0", "draw": [ $circle ] }"""))
    }

    @Test fun `text that doubles, and more names and places to tap than anybody needs`() {
        val doubling = (1..60).joinToString { """"a$it": "a${it - 1} + a${it - 1}"""" }
        assertTrue("This text is too long" in survives("""{ "size": [100, 100], "let": { "a0": "'0123456789'", $doubling }, "draw": [ $circle ] }"""))
        val joined = """{ "type": "text", "text": "${"{a}".repeat(20_000)}" }"""
        for (text in listOf(joined, joined.replace("\"{a}", "\"{time.seconds}{a}"), joined.replace("\"text\", \"text\"", "\"path\", \"d\"")))
            assertEquals(listOf("This text is too long"), survives("""{ "size": [100, 100], "let": { "a": "'${"x".repeat(20_000)}'" }, "draw": [ $text ] }"""))
        assertEquals(listOf("There are more than 500 names"), survives("""{ "size": [100, 100], "let": { ${(1..9_000).joinToString { """"a$it": 1""" }} }, "draw": [ $circle ] }"""))
        val taps = List(5_000) { """{ "do": "refresh", "count": 40 }""" }.joinToString()
        val many = """{ "size": [100, 100], "draw": [ $circle ], "taps": [ $taps ] }"""
        assertTrue("places to tap" in survives(many).single())
        assertTrue(paint(many).taps.size <= 80)
    }

    @Test fun `more movement than the player can hold is left out, and still text on top is not`() {
        val busy = """{ "type": "repeat", "count": 200, "draw": [ { "type": "circle", "cx": "sin(t + i) * 5 + cos(t * i)", "cy": "cos(t + i) * 5 + sin(t * i)", "r": "2 + sin(t * 3 + i) * cos(t + i) * sin(t - i)", "fill": "#FFFFFF" } ] }"""
        val drawing = paint(widget(busy, busy.replace("t * 3", "t * 4"), """{ "type": "text", "text": "On top", "fill": "#FFFFFF" }"""))
        assertEquals(1, drawing.problems.size)
        assertTrue("changes with time" in drawing.problems.single().message)
        val document = Document(drawing.bytes)
        assertTrue(document.drawn("DrawCircle").size > 100)
        assertEquals(listOf("On top"), document.texts)
    }

    @Test fun `the same movement in many places is worked out once`() {
        val document = document(widget("""{ "type": "repeat", "count": 200, "draw": [ { "type": "circle", "cx": "i", "cy": "sin(t * 2) * 6 + cos(t) * 3", "r": 1, "fill": "#FFFFFF" } ] }"""))
        assertEquals(200, document.drawn("DrawCircle").size)
        assertTrue(document.lines.count { it.startsWith("FloatExpression") } < 5)
    }

    @Test fun `enormous sizes`() {
        for (number in listOf("1e9", "1e30", "1e300", "1e999", "-1e30", "0", "NaN", "\"1 / 0\"", "\"t / 0\"", "\"1e999 * t\"", "\"0 / 0\"")) {
            for (shape in listOf(
                """{ "type": "wave", "y": 5, "length": $number, "fill": "#FFFFFF" }""", """{ "type": "wave", "y": 5, "width": $number, "x": 5, "stroke": "#FFFFFF" }""",
                """{ "type": "wave", "y": $number, "height": $number, "x": $number, "depth": $number, "speed": $number, "fill": "#FFFFFF" }""",
                """{ "type": "rect", "x": $number, "y": $number, "width": $number, "height": $number, "rx": $number, "fill": "#FFFFFF" }""",
                """{ "type": "circle", "cx": $number, "r": $number, "strokeWidth": $number, "stroke": "#FFFFFF", "scale": $number, "rotate": $number, "translate": [$number, $number] }""",
                """{ "type": "arc", "r": $number, "from": $number, "sweep": $number, "stroke": "#FFFFFF" }""",
                """{ "type": "text", "text": "Hello you", "size": $number, "maxWidth": $number, "lines": $number, "weight": $number, "fill": "#FFFFFF" }""",
                """{ "type": "chart", "over": [1, $number, 3], "x": $number, "width": $number, "height": $number, "min": $number, "stroke": "#FFFFFF", "fill": "#FFFFFF" }""",
                """{ "type": "circle", "r": 5, "fill": { "radial": [$number, $number, $number], "colors": ["#FFFFFF", "#000000"], "stops": [$number, $number] } }""",
                """{ "type": "circle", "r": 5, "fill": "#FFFFFF", "opacity": $number, "clip": { "type": "rect", "x": $number, "width": $number, "height": 5, "rx": $number } }""",
            )) survives(widget(circle, shape))
        }
        survives(widget(circle, more = """"loop": 1e999,"""))
    }

    @Test fun `text without end`() {
        val words = "word ".repeat(38_000)
        val fields = listOf("", """"maxWidth": 100,""", """"maxWidth": 1e9,""", """"maxWidth": 60, "lines": 12,""", """"maxWidth": 1e-9,""")
        for (text in listOf(words, "x".repeat(190_000), "\\n".repeat(90_000), "🌧".repeat(90_000), "{".repeat(190_000), "{t}".repeat(60_000), "{time} $words")) {
            for (more in fields) survives(widget("""{ "type": "text", $more "text": "$text", "fill": "#FFFFFF" }"""))
        }
        survives(widget("""{ "type": "circle", "r": "${"1+".repeat(90_000)}1", "fill": "#FFFFFF" }"""))
        survives(widget("""{ "type": "circle", "r": "${"(".repeat(190_000)}", "fill": "#FFFFFF" }"""))
        survives(widget("""{ "type": "circle", "r": 5, "fill": "rgba(1${" ".repeat(190_000)}" }"""))
        survives(widget(circle, more = """"name": "$words", "taps": [{ "do": "refresh", "label": "$words" }],"""))
        val story = data("f" to """{"title":"$words"}""")
        assertEquals(emptyList<String>(), survives(widget("""{ "type": "text", "text": "{f.title}", "maxWidth": 100, "lines": 3, "fill": "#FFFFFF" }""", more = """"data": { "f": { "type": "feed", "url": "https://a.example" } },"""), story))
    }

    @Test fun `a path without end`() {
        val long = "M 0 0" + " L 1 1".repeat(30_000)
        assertEquals(listOf("This path is too long. Draw it with fewer points"), survives(widget("""{ "type": "path", "d": "$long", "fill": "#FFFFFF" }""")))
        assertEquals(1, survives(widget("""{ "type": "path", "d": "M 0 0${" 1 1".repeat(3_900)}", "fill": "#FFFFFF" }""", """{ "type": "circle", "r": 5, "fill": "#FFFFFF", "clip": "$long" }""")).size)
        survives(widget("""{ "type": "repeat", "count": 200, "draw": [ { "type": "path", "d": "M 0 0${" L 1 1".repeat(3_900)}", "fill": "#FFFFFF" } ] }"""))
        survives(widget("""{ "type": "path", "d": "M 1e38 1e38 A 1e38 1e38 0 0 1 -1e38 9 S 1e38 1e38 -1e38 -1e38", "fill": "#FFFFFF" }"""))
    }

    @Test fun `lists that are empty or far too long`() {
        val shapes = arrayOf(
            """{ "type": "chart", "over": [], "width": 100, "height": 50, "stroke": "#FFFFFF" }""",
            """{ "type": "chart", "over": [5], "width": 100, "height": 50, "stroke": "#FFFFFF" }""",
            """{ "type": "chart", "over": [5, 5, 5], "width": 100, "height": 50, "stroke": "#FFFFFF", "fill": "#FFFFFF" }""",
            """{ "type": "chart", "over": [null, 1, 2], "width": 100, "height": 50, "stroke": "#FFFFFF", "dot": 3 }""",
            """{ "type": "repeat", "over": [], "draw": [ $circle ] }""", """{ "type": "repeat", "count": 3, "draw": [] }""", """{ "type": "group", "draw": [] }""",
            """{ "type": "circle", "r": 5, "fill": "#FFFFFF", "translate": [], "rotate": [], "scale": [], "pivot": [] }""",
            """{ "type": "path", "d": "M 0 0 L 5 5", "trim": [], "stroke": "#FFFFFF" }""", """{ "type": "text", "text": "", "fill": "#FFFFFF" }""",
        )
        assertEquals(emptyList<String>(), survives(widget(*shapes, more = """"let": {}, "taps": [], "data": {},""")))
        assertEquals(emptyList<String>(), survives("""{ "size": [100, 100], "draw": [] }"""))
        val many = List(15_000) { "\"#111111\"" }.joinToString()
        assertEquals(listOf("A gradient needs 2 to 30 \"colors\""), survives(widget("""{ "type": "circle", "r": 5, "fill": { "linear": [0, 0, 5, 5], "colors": [$many] } }""")))
        survives(widget("""{ "type": "chart", "over": [${"1, 2, ".repeat(30_000)} 1], "width": 100, "height": 50, "stroke": "#FFFFFF" }"""))
        survives(widget("""{ "type": "group", "draw": [ ${"5, ".repeat(60_000)} 5 ] }"""))
    }

    /** What the player draws for one of the two, as it goes through the list from top to bottom. */
    private fun Document.lines(theme: Int): List<String> {
        var now = Theme.UNSPECIFIED
        return operations.zip(lines).mapNotNull { (operation, line) ->
            if (operation is Theme) now = line.substringAfter("SET_THEME ").toInt()
            line.takeIf { operation !is Theme && (now == theme || now == Theme.UNSPECIFIED) && line.startsWith("Draw") }
        }
    }

    @Test fun `day and night fit into one drawing`() {
        val motion = Drawings.parse("""{ "size": [100, 100], "background": "{dark ? '#000080' : '#ffff00'}", "draw": [
            { "type": "circle", "cx": "50 + 10 * sin(t)", "cy": 50, "r": "dark ? 20 : 30", "fill": "#fff" }, { "type": "path", "d": "M 0 0 L 10 10", "stroke": "#fff" }, { "type": "text", "x": 5, "y": 90, "size": 9, "text": "{time}" }
        ], "taps": [ { "do": "refresh" } ] }""")
        val day = Document(MotionPainter(motion, Drawings.stage(motion)).paint().bytes)
        val night = Document(MotionPainter(motion, Drawings.stage(motion, dark = true)).paint().bytes)
        val drawing = MotionPainter(motion, Drawings.stage(motion)).paint(Drawings.stage(motion, dark = true))
        val both = Document(drawing.bytes)
        assertEquals(emptyList<Problem>(), drawing.problems)
        assertEquals(1, drawing.taps.size)
        assertEquals(day.drawn("DrawCircle").size, both.lines(Theme.LIGHT).count { it.startsWith("DrawCircle") })
        for ((theme, alone) in listOf(Theme.LIGHT to day, Theme.DARK to night)) assertEquals(alone.lines(theme).map { it.substringBefore(' ') }, both.lines(theme).map { it.substringBefore(' ') })
        assertTrue(both.lines(Theme.LIGHT).any { it.endsWith(" 30.0") } && both.lines(Theme.LIGHT).none { it.endsWith(" 20.0") })
        assertTrue(both.lines(Theme.DARK).any { it.endsWith(" 20.0") } && both.lines(Theme.DARK).none { it.endsWith(" 30.0") })
        // What is worked out or remembered must not belong to one of them only, because both use it.
        var now = Theme.UNSPECIFIED
        both.operations.zip(both.lines).forEach { (operation, line) ->
            if (operation is Theme) now = line.substringAfter("SET_THEME ").toInt()
            if (operation is VariableProvider) assertEquals(line, Theme.UNSPECIFIED, now)
        }
        assertEquals("The path is there once", 1, both.operations.count { it is PathData && "$it".contains("10.0") })
        for (name in Drawings.FIXTURES) Drawings.parse(Drawings.fixture(name)).let { Document(MotionPainter(it, Drawings.stage(it)).paint(Drawings.stage(it, dark = true), 2f).bytes) }
    }

    @Test fun `places to tap in the drawing never cover each other`() {
        val motion = Drawings.parse("""{ "name": "Pad", "size": [100, 100], "data": { "n": { "type": "counter" } }, "draw": [], "taps": [
            { "area": [10, 10, 80, 40], "do": "add:n", "label": "Wide" }, { "area": [40, 0, 20, 100], "do": "reset:n", "label": "Tall" } ] }""")
        val drawing = MotionPainter(motion, Drawings.stage(motion)).paint(density = 2f)
        val areas = Document(drawing.bytes).operations.filterIsInstance<ClickArea>().map { area ->
            fun number(name: String) = ClickArea::class.java.getDeclaredField(name).apply { isAccessible = true }.getFloat(area)
            area.id to listOf("mLeft", "mTop", "mRight", "mBottom").map(::number)
        }
        fun at(x: Float, y: Float) = areas.filter { (_, area) -> x > area[0] && x < area[2] && y > area[1] && y < area[3] }.map { it.first }
        for (x in 1..199 step 6) for (y in 1..199 step 6) {
            val expected = if (x in 80..120) MotionPainter.tapId(1) else if (x in 20..180 && y in 20..100) MotionPainter.tapId(0) else MotionPainter.ELSEWHERE
            assertEquals("$x, $y", listOf(expected), at(x.toFloat(), y.toFloat()))
        }
        assertEquals(emptyList<Problem>(), drawing.problems)
        assertTrue(Document(MotionPainter(motion, Drawings.stage(motion)).paint().bytes).operations.none { it is ClickArea })
    }

    /** Takes a good drawing and puts odd things in odd places. */
    @Test fun `whatever an AI gets wrong, there is a drawing and no crash`() {
        val random = Random(11)
        val odd = listOf(
            "null", "true", "-1", "0", "1e40", "\"\"", "\"t\"", "\"{t}\"", "\"{time}\"", "\"none\"", "\"-\"", "\"phone\"", "\"cups.value\"", "\"'a'\"", "\"#FFF\"", "\"M 0 0\"", "\"a.b[0]\"",
            "[]", "[1]", "[1, 2]", "[1, 2, 3, 4]", "[\"t\", \"sin(t)\"]", "[null]", "[[]]", "{}", "{ \"type\": \"rect\" }", "{ \"colors\": [] }", "{ \"mix\": [\"#FFF\", \"#000\"], \"by\": \"t\" }",
        ).map(Json::parseToJsonElement)

        fun broken(element: JsonElement, chance: Double): JsonElement = when {
            random.nextDouble() < chance -> odd.random(random)
            element is JsonObject -> JsonObject(element.mapValues { (name, value) -> if (name == "type" && value is JsonPrimitive) value else broken(value, chance) })
            element is JsonArray -> JsonArray(element.map { broken(it, chance) })
            else -> element
        }
        for (name in listOf("cat", "scoreboard", "water")) {
            val whole = Json.parseToJsonElement(Drawings.fixture(name)) as JsonObject
            repeat(150) {
                val json = JsonObject(broken(JsonObject(whole - "size"), 0.02).let { it as? JsonObject ?: JsonObject(emptyMap()) } + ("size" to whole.getValue("size"))).toString()
                val motion = (Motion.parse(json) as? Parsed.Right)?.motion ?: return@repeat
                for (apart in listOf(false, true)) Document(MotionPainter(motion, Drawings.stage(motion, clocksApart = apart)).paint().bytes)
            }
        }
    }

    @Test fun `sums over very long lists do not keep the phone busy`() {
        val sums = List(100) { "sum(x.n)" }.joinToString(" + ")
        val drawing = """{ "size": [100, 100], "data": { "x": { "type": "rest", "url": "https://a.example/" } }, "draw": [
            { "type": "repeat", "count": 200, "draw": [{ "type": "circle", "cx": "$sums", "cy": "$sums", "r": 5, "fill": "#ffffff" }] }] }"""
        val numbers = kotlinx.serialization.json.JsonArray(List(100_000) { kotlinx.serialization.json.JsonPrimitive(1) })
        val motion = (Motion.parse(drawing) as Parsed.Right).motion
        val start = System.nanoTime()
        val painted = MotionPainter(motion, Stage(100f, 100f, java.time.ZonedDateTime.now(), java.util.Locale.US, { text, size, _, _, _ -> text.length * size }, mapOf("x" to kotlinx.serialization.json.buildJsonObject { put("n", numbers) }))).paint()
        assertTrue("${painted.problems}", painted.problems.single().message.startsWith("There is too much to work out"))
        assertTrue("It took ${(System.nanoTime() - start) / 1_000_000} ms", System.nanoTime() - start < 5_000_000_000)
    }
}
