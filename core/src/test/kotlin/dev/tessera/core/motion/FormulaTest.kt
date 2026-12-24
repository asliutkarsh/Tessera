package dev.tessera.core.motion

import androidx.compose.remote.core.operations.utilities.AnimatedFloatExpression
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class FormulaTest {
    /** Stands in for the player: keeps what a formula cuts off, and can work out what it would show at a certain time. */
    private class Player(private val values: Map<String, Value>) : Scope {
        private val kept = mutableListOf<FloatArray>()
        val missed = mutableListOf<String>()

        override fun find(name: String) = values[name]
        override fun call(name: String, arguments: List<Value>): Value? = null
        override fun keep(code: FloatArray): Float {
            kept += code
            return variable(kept.size + 1)
        }

        override fun missed(path: String) {
            missed += path
        }

        fun at(t: Float, value: Value): Double {
            if (value !is Value.Live) return (value as Value.Num).value
            val known = mutableListOf(0f, t)
            fun work(code: FloatArray): Float {
                assertTrue("The player takes 32 parts and this has ${code.size}", code.size <= 32)
                val ready = code.map { if (it.isNaN() && id(it) < 1000) known[id(it)] else it }.toFloatArray()
                return AnimatedFloatExpression().eval(ready)
            }
            kept.forEach { known += work(it) }
            return work(value.code).toDouble()
        }
    }

    private fun evaluate(formula: String, vararg values: Pair<String, Value>) = Formula.parse(formula).evaluate(Player(values.toMap()))
    private fun number(formula: String, vararg values: Pair<String, Value>) = (evaluate(formula, *values) as Value.Num).value
    private fun data(json: String) = Value.of(Json.parseToJsonElement(json))
    private fun same(expected: Double, formula: String) = assertEquals(formula, expected, number(formula), 1e-9)

    private fun failure(formula: String, vararg values: Pair<String, Value>): String {
        try {
            evaluate(formula, *values)
        } catch (e: FormulaException) {
            return e.message!!
        }
        throw AssertionError("$formula should have failed")
    }

    private fun assertMoves(formula: String, times: List<Float> = TIMES) {
        val live = Player(mapOf("t" to Value.Live(floatArrayOf(variable(1)))))
        val compiled = Formula.parse(formula).evaluate(live)
        for (t in times) {
            val direct = number(formula, "t" to Value.Num(t.toDouble()))
            val shown = live.at(t, compiled)
            // Zero is what an impossible number is replaced with here, which the player cannot do.
            if (!shown.isFinite()) assertTrue("$formula at $t", direct == 0.0 || direct > Float.MAX_VALUE)
            else assertEquals("$formula at $t", direct, shown, 2e-3 * maxOf(1.0, abs(direct)))
        }
    }

    @Test fun `what binds tighter goes first`() {
        same(7.0, "1 + 2 * 3")
        same(9.0, "(1 + 2) * 3")
        same(3.0, "10 - 4 - 3")
        same(2.0, "12 / 3 / 2")
        same(2.0, "1 + 10 % 3")
        same(1.0, "1 + 1 > 1 && 2 * 2 == 4")
        same(1.0, "1 || 0 && 0")
        same(0.0, "1 < 0 == 1")
        same(0.5, " 1/2 ")
        same(1500.5, "1.5e3 + .5")
    }

    @Test fun `a minus in front belongs to what follows it`() {
        same(-6.0, "-2 * 3")
        same(5.0, "2 - -3")
        same(1.0, "-1 + 2")
        same(4.0, "--4")
        same(-3.0, "-(1 + 2)")
        same(1.0, "+1")
        same(1.0, "!0")
        same(0.0, "!3")
        same(1.0, "!-3")
        assertEquals(-4.0, number("-a.b * 2", "a" to data("""{"b":2}""")), 0.0)
    }

    @Test fun `a choice can hold other choices on both sides`() {
        same(1.0, "1 ? 1 : 2")
        same(3.0, "0 ? 1 : 0 ? 2 : 3")
        same(2.0, "1 ? 0 ? 1 : 2 : 3")
        same(2.0, "1 > 2 ? 1 : 2")
        same(0.0, "-1 ? 1 : 0")
        assertEquals(Value.Text("yes"), evaluate("5 >= 5 ? 'yes' : \"no\""))
        assertEquals("only the side that is chosen is worked out", 1.0, number("1 ? 1 : nothing"), 0.0)
    }

    @Test fun `texts can be compared, joined and are true when there is something in them`() {
        val sky = "sky" to Value.Text("rain")
        assertEquals(1.0, number("sky == 'rain' || sky == 'drizzle'", sky), 0.0)
        assertEquals(1.0, number("sky != 'snow'", sky), 0.0)
        assertEquals(Value.Text("rain!"), evaluate("sky + '!'", sky))
        assertEquals("numbers have no needless decimals", Value.Text("Level 3"), evaluate("'Level ' + 6 / 2"))
        assertEquals("an address may send a number as text", 5.0, number("a + 0 == a ? 0 : a * 2", "a" to Value.Text("2.5")), 0.0)
        assertEquals(1.0, number("a == 5", "a" to Value.Text("5")), 0.0)
        assertEquals(1.0, number("'' ? 0 : 1"), 0.0)
        assertEquals(1.0, number("name ? 1 : 0", "name" to Value.Text("0")), 0.0)
        assertEquals(4.0, number("len('Pune')"), 0.0)
    }

    @Test fun `members, entries and entries from the end`() {
        val w = "w" to data("""{"now":{"temp":21.5,"night":true},"days":[{"high":30},{"high":28},{"high":26}],"grid":[[1,2],[3,4]]}""")
        assertEquals(21.5, number("w.now.temp", w), 0.0)
        assertEquals("true is 1", 1.0, number("w.now.night", w), 0.0)
        assertEquals(28.0, number("w.days[1].high", w), 0.0)
        assertEquals(26.0, number("w.days[-1].high", w), 0.0)
        assertEquals(30.0, number("w.days[-3].high", w), 0.0)
        assertEquals(26.0, number("w.days[len(w.days) - 1]['high']", w), 0.0)
        assertEquals(3.0, number("w.grid[1][0]", w), 0.0)
    }

    @Test fun `what is not there is reported, unless someone asks whether it is there`() {
        fun missed(formula: String): List<String> {
            val player = Player(mapOf("w" to data("""{"now":{"temp":5,"gust":null},"days":[{"high":1}]}""")))
            Formula.parse(formula).evaluate(player)
            return player.missed
        }
        assertEquals(listOf("w.now.temperature"), missed("w.now.temperature"))
        assertEquals("only the first wrong step", listOf("w.today"), missed("w.today.high + 1"))
        assertEquals(listOf("w.days[3]"), missed("w.days[3].high"))
        assertEquals(listOf("w.days[-2]"), missed("w.days[-2].high"))
        assertEquals("a number has no parts", listOf("w.now.temp.value"), missed("w.now.temp.value"))
        assertEquals("a list has no names", listOf("w.days.high"), missed("w.days.high"))
        assertEquals("the sender knows this name", emptyList<String>(), missed("w.now.gust"))
        assertEquals(emptyList<String>(), missed("has(w.today) && has(w.days[5].high)"))
        assertEquals(1.0, number("has(w.days[0]) && !has(w.days[1])", "w" to data("""{"days":[1]}""")), 0.0)
        assertEquals("nothing was sent for it", 0.0, number("has(w.gust)", "w" to data("""{"gust":null}""")), 0.0)
        assertEquals(Value.Missing, evaluate("w.now.temp", "w" to data("{}")))
    }

    @Test fun `numbers that have not arrived count as 0 but are known to be made up`() {
        val none = "w" to data("{}")
        assertEquals(Value.Num(170.0, isKnown = false), evaluate("170 - w.now.humidity * 1.5", none))
        assertEquals(Value.Num(5.0, isKnown = false), evaluate("mix(5, w.a, 0)", none))
        assertEquals(Value.Missing, evaluate("w.now.humidity", none))
        assertTrue((evaluate("170 - w.humidity", "w" to data("""{"humidity":10}""")) as Value.Num).isKnown)
        assertEquals(0.0, number("w.level > 20 ? 1 : 0", none), 0.0)
        assertEquals(Value.Text("Now –"), evaluate("'Now ' + w.now.text", none))
        assertEquals(0.0, number("w.now.sky == 'rain'", none), 0.0)
        val player = Player(mapOf("t" to Value.Live(floatArrayOf(variable(1))), none))
        assertEquals("the same when it moves", 10.0, player.at(2f, Formula.parse("(5 - w.a) * t").evaluate(player)), 0.0)
    }

    @Test fun `lists have a lowest, a highest, a sum, an average and a length`() {
        val values = arrayOf(
            "list" to data("[3, 1, 2]"), "days" to data("""[{"high":30,"low":"12"},{"high":25,"low":"9.5"},{"other":1}]"""),
            "rows" to data("[[1, 100], [2, 300]]"), "none" to data("[]"), "w" to data("{}"),
        )
        fun check(expected: Double, formula: String) = assertEquals(formula, expected, number(formula, *values), 1e-9)
        check(1.0, "min(list)")
        check(3.0, "max(list)")
        check(6.0, "sum(list)")
        check(2.0, "average(list)")
        check(3.0, "len(list)")
        check(30.0, "max(days, 'high')")
        check(9.5, "min(days, 'low')")
        check(27.5, "average(days, 'high')")
        check(300.0, "max(rows, 1)")
        check(0.0, "len(none) + len(w.days)")
        for (formula in listOf("max(none)", "min(w.days)", "sum(w.days)", "average(w.days, 'high')", "max(w.days, 'high')")) {
            assertEquals("$formula before anything has arrived", Value.Missing, evaluate(formula, *values))
        }
        check(5.0, "max(w.count, 5)")
    }

    @Test fun `typical mistakes are explained`() {
        assertEquals("There is no value called \"foo\"", failure("foo + 1"))
        assertEquals("There is no function called \"wobble\" that takes 1", failure("wobble(3)"))
        assertEquals("There is no function called \"clamp\" that takes 2", failure("clamp(3, 1)"))
        assertEquals("Expected \")\" in the formula \"sin(1\"", failure("sin(1"))
        assertEquals("Expected \":\" in the formula \"1 ? 2\"", failure("1 ? 2"))
        assertEquals("Did not expect \"2\" in the formula \"1 2\"", failure("1 2"))
        assertEquals("Did not expect \"= 3\" in the formula \"1 = 3\"", failure("1 = 3"))
        assertEquals("Something is missing at the end in the formula \"2 *\"", failure("2 *"))
        assertEquals("Something is missing at the end in the formula \"\"", failure(""))
        assertEquals("Text is not closed in the formula \"'abc\"", failure("'abc"))
        assertEquals("Expected a name after \".\" in the formula \"t. + 1\"", failure("t. + 1"))
        assertTrue("Did not expect \"#\"" in failure("#fff"))
        assertEquals("\"warm\" is not a number", failure("w * 2", "w" to Value.Text("warm")))
        assertEquals("This is a list or an object, not a number", failure("w * 2", "w" to data("[1]")))
    }

    @Test fun `what has to be known now cannot change with time`() {
        val t = "t" to Value.Live(floatArrayOf(variable(1)))
        assertTrue("cannot change with time" in failure("rnd(t)", t))
        assertTrue("cannot change with time" in failure("list[t]", t, "list" to data("[1]")))
        assertTrue("changes with time" in failure("t > 3 ? 'many' : 'few'", t))
        assertTrue("it would be left out without a word", "changes with time" in failure("'Score ' + t", t))
        assertTrue("changes with time" in failure("t == '3'", t))
    }

    @Test fun `an impossible number is 0 and never spreads`() {
        for (formula in listOf("1 / 0", "sqrt(-1)", "ln(0)", "pow(10, 999)", "0 / 0", "exp(1e9)", "asin(2)")) same(0.0, formula)
        assertTrue(number("1e999").isFinite())
        assertEquals(0.0, number("a", "a" to data("1e999")), 0.0)
        assertEquals("\"NaN\" is not a number", failure("a * 1", "a" to Value.Text("NaN")))
        val scope = Player(emptyMap())
        assertTrue(Maths(scope).float(Value.Num(1e300)).isFinite())
        assertTrue(Maths(scope).float(evaluate("-1e300")).isFinite())
    }

    @Test fun `random numbers stay where they are and between their limits`() {
        val scattered = (0 until 200).map { number("rnd($it)") }
        assertTrue(scattered.all { it in 0.0..1.0 })
        assertEquals("they are all different", 200, scattered.toSet().size)
        assertEquals("and spread out", 0.5, scattered.average(), 0.07)
        assertEquals(scattered[7], number("rnd(7)"), 0.0)
        assertTrue((0 until 200).map { number("rnd($it, -20, -10)") }.all { it in -20.0..-10.0 })
    }

    @Test fun `movements start at 0 and end at 1`() {
        for (name in listOf("ease", "easeIn", "easeOut", "spring")) {
            assertEquals(name, 0.0, number("$name(0)"), 1e-9)
            assertEquals(name, 1.0, number("$name(1)"), 0.01)
            assertEquals("$name does not run on", number("$name(1)"), number("$name(7)"), 0.0)
            assertEquals("$name does not start early", 0.0, number("$name(-7)"), 1e-9)
        }
        assertTrue(number("easeIn(0.3)") < 0.3 && number("easeOut(0.3)") > 0.3)
        assertTrue("it goes a little too far", (1..9).any { number("spring(0.$it)") > 1.0 })
        assertEquals(0.5, number("smoothstep(10, 20, 15)"), 1e-9)
        for (name in listOf("pulse", "pingpong")) for (x in listOf(-1.0, 0.0, 1.0, 5.0)) {
            assertEquals("$name($x)", 0.0, number("$name($x)"), 1e-9)
            assertEquals("$name($x + 0.5)", 1.0, number("$name($x + 0.5)"), 1e-9)
        }
        same(0.25, "fract(-1.75)")
        same(1.0, "-5 % 3")
        same(3.0, "round(2.5)")
        same(180.0, "deg(pi)")
        same(1.0, "deg(rad(1))")
        same(2.0, "clamp(1, 2, 3)")
        same(7.0, "mix(4, 10, 0.5)")
    }

    @Test fun `the player gets the same results for every function and operator`() {
        val operators = listOf("+", "-", "*", "/", "%", "<", ">", "<=", ">=", "==", "!=", "&&", "||")
        val functions = mapOf(
            1 to listOf(
                "sin", "cos", "tan", "asin", "acos", "atan", "sqrt", "abs", "sign", "floor", "ceil", "round", "exp", "ln", "fract", "rad", "deg",
                "pulse", "pingpong", "ease", "easeIn", "easeOut", "spring", "-", "!",
            ),
            2 to listOf("atan2", "pow", "min", "max"),
            3 to listOf("clamp", "mix", "smoothstep", "min", "max"),
        )
        // Something short, something that is worth keeping, and constants on every other place.
        for (moving in listOf("t", "(t * 0.5 + sin(t))")) {
            for (operator in operators) for (constant in listOf("2", "0.75", "-1.5")) {
                assertMoves("$moving $operator $constant")
                assertMoves("$constant $operator $moving")
                assertMoves("$moving $operator (t - $constant)")
            }
            for ((count, names) in functions) for (name in names) for (place in 0 until count) {
                val arguments = listOf("0.5", "3", "1.25").take(count).toMutableList()
                arguments[place] = moving
                assertMoves("$name(${arguments.joinToString()})")
            }
            assertMoves("$moving > 1 ? $moving : 3")
            assertMoves("$moving > 1 && $moving < 2 ? 5 : $moving * 2")
        }
        assertMoves("t == 2", listOf(2f, 1.9f))
        assertMoves("t != 2", listOf(2f, 1.9f))
        assertMoves("t <= 2 && t >= 2", listOf(2f, 1.9f))
        assertMoves("t && 5")
        assertMoves("rnd(4, t, 9)")
        assertMoves("100 * t / 0")
    }

    @Test fun `long formulas are cut up for the player`() {
        assertMoves((1..100).joinToString(" + ") { "sin(t * $it) / $it" })
        assertMoves((1..30).fold("t") { inner, i -> "sin($inner + $i)" })
        assertMoves((1..30).joinToString(" : ") { "t > ${32 - it} ? $it" } + " : 0")
        assertMoves((1..40).joinToString(" * ") { "(1 + t / (100 + t))" })
        assertMoves("clamp(${List(3) { "mix(sin(t) * 5 + $it, cos(t * 3) + $it, pulse(t / 3 + $it))" }.joinToString()})")
    }

    @Test fun `any mix of functions moves as it should`() {
        val random = Random(7)
        fun build(depth: Int): String = if (depth == 0) listOf("t", "0.7", "2", "-1.3", "fract(t)").random(random) else {
            fun part() = build(random.nextInt(depth))
            when (random.nextInt(9)) {
                0 -> "(${part()} + ${part()})"
                1 -> "(${part()} - ${part()})"
                2 -> "sin(${part()}) * ${part()}"
                3 -> "mix(${part()}, ${part()}, pulse(${part()}))"
                4 -> "clamp(${part()}, -2, ${part()})"
                5 -> "ease(${part()})"
                6 -> "(cos(${part()}) + 1.1) / 3"
                7 -> "max(${part()}, ${part()}, -1)"
                else -> "abs(${part()})"
            }
        }
        repeat(400) { assertMoves(build(5), listOf(0.31f, 1.77f)) }
    }

    @Test fun `a formula that is far too long is refused instead of using up the stack`() {
        assertTrue("too many brackets" in failure("(".repeat(50_000)))
        assertTrue("too much" in failure("-".repeat(50_000) + "1"))
        assertTrue("too much" in failure(List(50_000) { "1" }.joinToString("+")))
        assertTrue("too many brackets" in failure("1?".repeat(50_000)))
        assertTrue("messages stay short", failure("1".repeat(50_000) + " x").length < 200)
        assertFalse(number(List(200) { "1" }.joinToString("+")) != 200.0)
    }

    private companion object {
        val TIMES = listOf(0.31f, 0.8f, 1.77f, 2.4f, 13.6f, 100.3f)

        /** How the player writes down a reference to another number. */
        fun variable(id: Int): Float = Float.fromBits(id or -0x800000)
        fun id(reference: Float): Int = reference.toRawBits() and 0x7FFFFF
    }
}
