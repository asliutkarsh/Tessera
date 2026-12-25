package dev.tessera.core.motion

import androidx.compose.remote.core.operations.utilities.AnimatedFloatExpression as Op
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

/** What a formula gives. All but [Live] are known when the widget is drawn. */
sealed interface Value {
    /** Data that has not arrived counts as 0, and what was worked out with it is not [isKnown], so that text can say so. */
    data class Num(val value: Double, val isKnown: Boolean = true) : Value
    data class Text(val value: String) : Value

    /** An object or a list from a data source. */
    data class Data(val json: JsonElement) : Value

    /** Text that the player puts together. [clock] is its pattern when it is nothing but a clock, and [ticker] what it counts when it only counts. */
    data class LiveText(val id: Int, val clock: String? = null, val ticker: Ticker? = null) : Value

    /** A number that keeps changing on the home screen, in the reverse Polish notation of the player. */
    class Live(val code: FloatArray) : Value

    /** There is no such value, for example because nothing has been downloaded yet. */
    data object Missing : Value

    companion object {
        fun of(json: JsonElement?): Value = when (json) {
            null, JsonNull -> Missing
            is JsonPrimitive -> when {
                json.isString -> Text(json.content)
                json.booleanOrNull != null -> Num(if (json.booleanOrNull == true) 1.0 else 0.0)
                else -> json.doubleOrNull?.let { Num(if (it.isFinite()) it else 0.0) } ?: Text(json.contentOrNull.orEmpty())
            }
            is JsonArray, is JsonObject -> Data(json)
        }

        fun of(condition: Boolean) = Num(if (condition) 1.0 else 0.0)
    }
}

open class FormulaException(message: String) : Exception(message)

/**
 * Where names come from, and where numbers go that change on the home screen.
 * A player takes at most 32 parts in one formula, so longer ones are cut up with [keep].
 */
interface Scope {
    fun find(name: String): Value?

    /** Functions of the drawing itself, such as `date`. Null when there is none with this name. */
    fun call(name: String, arguments: List<Value>): Value?

    /** Has the player work [code] out once per frame, and gives back what stands for the result. */
    fun keep(code: FloatArray): Float

    /** Told about a [path] into the data that leads nowhere. */
    fun missed(path: String) = Unit

    /** Told about how much there is to work out. An entry of a list is one, and so is a function. */
    fun spend(work: Int) = Unit
}

/** For asking whether something is there, which is no mistake when it is not. */
private class Quiet(scope: Scope) : Scope by scope {
    override fun missed(path: String) = Unit
}

/** A small language for numbers: `sin(t * 2) * 6 + 80`, `w.now.temp > 25 ? 1 : 0.4`. */
class Formula private constructor(private val root: Node) {
    fun evaluate(scope: Scope): Value = root.evaluate(scope)

    private sealed interface Node {
        fun evaluate(scope: Scope): Value
    }

    private class Literal(val value: Value) : Node {
        override fun evaluate(scope: Scope) = value
    }

    private class Name(val name: String) : Node {
        override fun evaluate(scope: Scope) = scope.find(name) ?: throw FormulaException("There is no value called \"$name\"")
        override fun toString() = name
    }

    private class Member(val of: Node, val key: Node) : Node {
        override fun evaluate(scope: Scope): Value {
            val parent = of.evaluate(scope)
            val key = key.evaluate(scope)
            if (parent == Value.Missing) return Value.Missing
            val json = (parent as? Value.Data)?.json
            val found = when (key) {
                is Value.Text -> (json as? JsonObject)?.get(key.value)
                is Value.Num -> (json as? JsonArray)?.let { it.getOrNull(if (key.value < 0) it.size + key.value.toInt() else key.value.toInt()) }
                is Value.Live, is Value.LiveText -> throw FormulaException("A number in [ ] cannot change with time")
                is Value.Data, Value.Missing -> null
            }
            // A null was sent on purpose, so the path to it is right.
            if (found == null) scope.missed(toString())
            return Value.of(found)
        }

        override fun toString() = when (val key = (key as? Literal)?.value) {
            is Value.Text -> "$of.${key.value}"
            is Value.Num -> "$of[${Maths.plain(key.value)}]"
            else -> "$of[…]"
        }
    }

    private class Choice(val condition: Node, val yes: Node, val no: Node) : Node {
        override fun evaluate(scope: Scope): Value {
            val condition = condition.evaluate(scope)
            if (condition !is Value.Live) return (if (condition.isTrue) yes else no).evaluate(scope)
            return Maths(scope).choose(condition, yes.evaluate(scope), no.evaluate(scope))
        }
    }

    private class Call(val name: String, val arguments: List<Node>) : Node {
        override fun evaluate(scope: Scope): Value {
            val values = arguments.map { it.evaluate(if (name == "has") Quiet(scope) else scope) }
            return scope.call(name, values)
                ?: Maths(scope).call(name, values)
                ?: throw FormulaException("There is no function called \"$name\" that takes ${values.size}")
        }
    }

    private class Parser(private val text: String) {
        private var at = 0
        private var parts = 0
        private var depth = 0

        fun parse(): Node {
            val node = choice()
            space()
            if (at < text.length) fail("Did not expect \"${text.substring(at).take(12)}\"")
            return node
        }

        private fun fail(message: String): Nothing = throw FormulaException("$message in the formula \"${text.take(80)}\"")

        private fun space() {
            while (at < text.length && text[at].isWhitespace()) at++
        }

        private fun take(symbol: String): Boolean {
            space()
            if (!text.startsWith(symbol, at)) return false
            at += symbol.length
            return true
        }

        private fun need(symbol: String) {
            if (!take(symbol)) fail("Expected \"$symbol\"")
        }

        private fun choice(): Node {
            if (++depth > MAX_DEPTH) fail("There are too many brackets")
            return choose().also { depth-- }
        }

        private fun choose(): Node {
            val condition = binary(0)
            if (!take("?")) return condition
            val yes = choice()
            need(":")
            return Choice(condition, yes, choice())
        }

        private fun binary(level: Int): Node {
            if (level == LEVELS.size) return unary()
            var left = binary(level + 1)
            while (true) {
                val symbol = LEVELS[level].firstOrNull(::take) ?: return left
                left = Call(symbol, listOf(left, binary(level + 1)))
            }
        }

        private fun unary(): Node = if (++parts > MAX_PARTS) fail("There is too much") else when {
            take("-") -> negative(unary())
            take("+") -> unary()
            take("!") -> Call("!", listOf(unary()))
            else -> member(primary())
        }

        private fun negative(node: Node): Node {
            val number = (node as? Literal)?.value as? Value.Num ?: return Call("-", listOf(Literal(Value.Num(0.0)), node))
            return Literal(Value.Num(0.0 - number.value))
        }

        private fun member(start: Node): Node {
            var node = start
            while (true) {
                node = when {
                    take(".") -> Member(node, Literal(Value.Text(name() ?: fail("Expected a name after \".\""))))
                    take("[") -> Member(node, choice()).also { need("]") }
                    else -> return node
                }
            }
        }

        private fun primary(): Node {
            space()
            val char = text.getOrNull(at) ?: fail("Something is missing at the end")
            if (char == '(') {
                at++
                return choice().also { need(")") }
            }
            if (char == '\'' || char == '"') {
                val end = text.indexOf(char, at + 1)
                if (end < 0) fail("Text is not closed")
                return Literal(Value.Text(text.substring(at + 1, end))).also { at = end + 1 }
            }
            if (char.isDigit() || char == '.') {
                val number = NUMBER.matchAt(text, at)?.value ?: fail("There is a mistake in a number")
                at += number.length
                return Literal(Value.Num(number.toDouble().coerceAtMost(Double.MAX_VALUE)))
            }
            val name = name() ?: fail("Did not expect \"$char\"")
            if (!take("(")) return CONSTANTS[name]?.let { Literal(Value.Num(it)) } ?: Name(name)
            val arguments = mutableListOf<Node>()
            if (!take(")")) {
                do arguments += choice() while (take(","))
                need(")")
            }
            return Call(name, arguments)
        }

        private fun name(): String? {
            space()
            return NAME.matchAt(text, at)?.value?.also { at += it.length }
        }
    }

    companion object {
        /** Reading and working out a formula takes some stack for each of these, and a hostile one has thousands. */
        private const val MAX_DEPTH = 100
        private const val MAX_PARTS = 400

        /** The loosest binding comes first. The longer symbols come before the ones that they start with. */
        private val LEVELS = listOf(
            listOf("||"), listOf("&&"), listOf("==", "!="), listOf("<=", ">=", "<", ">"), listOf("+", "-"), listOf("*", "/", "%"),
        )
        private val NUMBER = Regex("""(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?""")
        private val NAME = Regex("""[A-Za-z_$][A-Za-z0-9_]*""")
        private val CONSTANTS = mapOf("pi" to PI, "PI" to PI, "tau" to 2 * PI, "true" to 1.0, "false" to 0.0)

        fun parse(text: String) = Formula(Parser(text).parse())
    }
}

val Value.isTrue: Boolean
    get() = when (this) {
        is Value.Num -> value > 0
        is Value.Text -> value.isNotEmpty()
        is Value.Data -> (json as? JsonArray)?.isNotEmpty() ?: true
        is Value.Live, is Value.LiveText -> true
        Value.Missing -> false
    }

/** Works with numbers now if they are known, and otherwise writes down how the player gets them. */
internal class Maths(private val scope: Scope) {
    fun call(name: String, arguments: List<Value>): Value? {
        scope.spend(1)
        if (name in listOf("==", "!=", "+") && arguments.any { it is Value.Text }) return texts(name, arguments)
        // Without its list, neither the name of a part nor what is in it says anything.
        if (name in LISTS && arguments.firstOrNull() == Value.Missing && arguments.drop(1).all { it is Value.Text }) return Value.Missing
        if (name == "has" && arguments.size == 1) return Value.of(arguments[0] != Value.Missing)
        if (name == "len" && arguments.size == 1) return Value.Num(size(arguments[0]).toDouble())
        (arguments.firstOrNull() as? Value.Data)?.let { list -> if (name in LISTS && arguments.size <= 2) return overList(name, list, arguments.getOrNull(1)) }
        val composed = composed(name, arguments)
        if (composed != null) return composed
        val function = FUNCTIONS[name to arguments.size] ?: return null
        if (arguments.none { it is Value.Live }) {
            val result = function.now(arguments.map(::number).toDoubleArray())
            return Value.Num(if (result.isFinite()) result else 0.0, isKnown = arguments.all { if (it is Value.Num) it.isKnown else it != Value.Missing })
        }
        return live(function.live(arguments.map(::code)))
    }

    fun choose(condition: Value.Live, yes: Value, no: Value): Value {
        if (yes is Value.Text || no is Value.Text) throw FormulaException("Text cannot be chosen by something that changes with time")
        return live(code(no) + code(yes) + code(condition) + Op.IFELSE)
    }

    fun number(value: Value): Double = when (value) {
        is Value.Num -> value.value
        is Value.Text -> value.value.trim().toDoubleOrNull()?.takeIf(Double::isFinite) ?: throw FormulaException("\"${value.value.take(30)}\" is not a number")
        is Value.Data -> throw FormulaException("This is a list or an object, not a number")
        is Value.Live, is Value.LiveText -> throw FormulaException("This number cannot change with time")
        Value.Missing -> 0.0
    }

    /** What the player reads for this number. */
    fun float(value: Value): Float = if (value is Value.Live) value.code.singleOrNull() ?: scope.keep(value.code) else still(value)

    private fun code(value: Value): FloatArray = if (value is Value.Live) value.code else floatArrayOf(still(value))

    /** What is not a number means something else to the player, and it cannot reckon with infinity. */
    private fun still(value: Value): Float = number(value).coerceIn(-Float.MAX_VALUE.toDouble(), Float.MAX_VALUE.toDouble()).toFloat()

    private fun live(code: FloatArray): Value.Live = Value.Live(if (code.size > MAX_PART) floatArrayOf(scope.keep(code)) else code)

    private fun call(name: String, vararg arguments: Value): Value =
        call(name, arguments.toList()) ?: throw FormulaException("There is no function called \"$name\"")

    private fun size(value: Value) = when (value) {
        is Value.Data -> (value.json as? JsonArray)?.size ?: (value.json as JsonObject).size
        is Value.Text -> value.value.length
        else -> 0
    }

    /** The lowest, highest, sum or average of a list. [key] says which part of each entry counts. */
    private fun overList(name: String, list: Value.Data, key: Value?): Value {
        // A server can answer with any number of them, and there may be such a sum for every shape.
        val entries = (list.json as? JsonArray).orEmpty().take(MAX_ENTRIES)
        scope.spend(entries.size)
        val numbers = entries.mapNotNull { entry ->
            val value = when (key) {
                null -> entry
                is Value.Text -> (entry as? JsonObject)?.get(key.value)
                else -> (entry as? JsonArray)?.getOrNull(number(key).toInt())
            }
            Value.of(value).takeIf { it is Value.Num || it is Value.Text }?.let(::number)
        }
        if (numbers.isEmpty()) return Value.Missing
        return Value.Num(
            when (name) {
                "min" -> numbers.min()
                "max" -> numbers.max()
                "sum" -> numbers.sum()
                else -> numbers.average()
            },
        )
    }

    private fun texts(name: String, arguments: List<Value>): Value {
        if (arguments.any { it is Value.Live || it is Value.LiveText }) throw FormulaException("Text cannot be put together with or compared to something that changes with time")
        val (left, right) = arguments.map { (it as? Value.Text)?.value ?: if (it is Value.Num && it.isKnown) plain(it.value) else if (name == "+") Texts.MISSING else "" }
        return when (name) {
            "==" -> Value.of(left == right)
            "!=" -> Value.of(left != right)
            else -> {
                if (left.length + right.length > MAX_TEXT) throw FormulaException("This text is too long")
                scope.spend((left.length + right.length) / 100)
                Value.Text(left + right)
            }
        }
    }

    private fun num(value: Double) = Value.Num(value)

    /** Functions made of others. What they use more than once is kept, so that it is worked out only once. */
    private fun composed(name: String, a: List<Value>): Value? {
        fun once(value: Value) = if (value is Value.Live && value.code.size > 1) Value.Live(floatArrayOf(scope.keep(value.code))) else value
        fun unit(value: Value) = once(call("clamp", value, num(0.0), num(1.0)))
        return when (name to a.size) {
            "%" to 2, "mod" to 2 -> {
                val x = once(a[0])
                val by = once(a[1])
                call("-", x, call("*", by, call("floor", call("/", x, by))))
            }
            "fract" to 1 -> once(a[0]).let { call("-", it, call("floor", it)) }
            "mix" to 3, "lerp" to 3 -> once(a[0]).let { call("+", it, call("*", call("-", a[1], it), a[2])) }
            "smoothstep" to 3 -> once(a[0]).let { from -> call("ease", call("/", call("-", a[2], from), call("-", a[1], from))) }
            // Slow, fast, slow.
            "ease" to 1, "easeInOut" to 1 -> unit(a[0]).let { x -> call("*", call("*", x, x), call("-", num(3.0), call("*", num(2.0), x))) }
            "easeIn" to 1 -> unit(a[0]).let { x -> call("*", call("*", x, x), x) }
            "easeOut" to 1 -> once(call("-", num(1.0), unit(a[0]))).let { x -> call("-", num(1.0), call("*", call("*", x, x), x)) }
            // Goes a little too far and comes back.
            "spring" to 1 -> unit(a[0]).let { x ->
                call("+", num(1.0), call("*", call("exp", call("*", num(-6.0), x)), call("*", num(-1.0), call("cos", call("*", num(9.0), x)))))
            }
            // 0 to 1 and back to 0, once for each whole number.
            "pingpong" to 1 -> call("-", num(1.0), call("abs", call("-", call("*", num(2.0), call("fract", a[0])), num(1.0))))
            // The same, but gentle at both ends.
            "pulse" to 1 -> call("-", num(0.5), call("*", num(0.5), call("cos", call("*", num(2 * PI), a[0]))))
            "rnd" to 1 -> num(random(number(a[0])))
            "rnd" to 3 -> num(random(number(a[0]))).let { call("mix", a[1], a[2], it) }
            else -> null
        }
    }

    private class Function(val now: (DoubleArray) -> Double, val live: (List<FloatArray>) -> FloatArray)

    companion object {
        /** Two texts that are put together again and again double every time, and a drawing may come from a stranger. */
        private const val MAX_TEXT = 20_000

        /** As many as the website takes. */
        private const val MAX_ENTRIES = 1_000

        /** Well below the 32 that one formula may have, so that two parts and what joins them always fit. */
        private const val MAX_PART = 9

        private val LISTS = listOf("min", "max", "sum", "average")

        /** Always the same for the same number, so that a star stays where it is. */
        fun random(seed: Double): Double = (sin(seed * 12.9898 + 78.233) * 43758.5453).let { it - floor(it) }

        /** Without a needless `.0`. */
        fun plain(value: Double): String = if (value == floor(value) && abs(value) < 1e15) value.toLong().toString() else value.toString()

        private fun direct(operation: Float, now: (DoubleArray) -> Double) =
            Function(now) { parts -> parts.reduce { all, part -> all + part } + operation }

        private fun truth(value: Boolean) = if (value) 1.0 else 0.0

        private val FUNCTIONS: Map<Pair<String, Int>, Function> = mapOf(
            "+" to 2 to direct(Op.ADD) { it[0] + it[1] },
            "-" to 2 to direct(Op.SUB) { it[0] - it[1] },
            "*" to 2 to direct(Op.MUL) { it[0] * it[1] },
            "/" to 2 to Function({ if (it[1] == 0.0) 0.0 else it[0] / it[1] }) { if (it[1].size == 1 && it[1][0] == 0f) floatArrayOf(0f) else it[0] + it[1] + Op.DIV },
            "pow" to 2 to direct(Op.POW) { it[0].pow(it[1]) },
            "min" to 2 to direct(Op.MIN) { minOf(it[0], it[1]) },
            "max" to 2 to direct(Op.MAX) { maxOf(it[0], it[1]) },
            "min" to 3 to Function({ it.min() }) { it[0] + it[1] + Op.MIN + it[2] + Op.MIN },
            "max" to 3 to Function({ it.max() }) { it[0] + it[1] + Op.MAX + it[2] + Op.MAX },
            "sin" to 1 to direct(Op.SIN) { sin(it[0]) },
            "cos" to 1 to direct(Op.COS) { kotlin.math.cos(it[0]) },
            "tan" to 1 to direct(Op.TAN) { kotlin.math.tan(it[0]) },
            "asin" to 1 to direct(Op.ASIN) { kotlin.math.asin(it[0]) },
            "acos" to 1 to direct(Op.ACOS) { kotlin.math.acos(it[0]) },
            "atan" to 1 to direct(Op.ATAN) { kotlin.math.atan(it[0]) },
            "atan2" to 2 to direct(Op.ATAN2) { kotlin.math.atan2(it[0], it[1]) },
            "sqrt" to 1 to direct(Op.SQRT) { kotlin.math.sqrt(it[0]) },
            "abs" to 1 to direct(Op.ABS) { abs(it[0]) },
            "sign" to 1 to direct(Op.SIGN) { kotlin.math.sign(it[0]) },
            "floor" to 1 to direct(Op.FLOOR) { floor(it[0]) },
            "ceil" to 1 to direct(Op.CEIL) { kotlin.math.ceil(it[0]) },
            "round" to 1 to Function({ floor(it[0] + 0.5) }) { it[0] + 0.5f + Op.ADD + Op.FLOOR },
            "exp" to 1 to direct(Op.EXP) { kotlin.math.exp(it[0]) },
            "ln" to 1 to direct(Op.LN) { kotlin.math.ln(it[0]) },
            "rad" to 1 to Function({ Math.toRadians(it[0]) }) { it[0] + (PI / 180).toFloat() + Op.MUL },
            "deg" to 1 to Function({ Math.toDegrees(it[0]) }) { it[0] + (180 / PI).toFloat() + Op.MUL },
            "clamp" to 3 to Function({ it[0].coerceAtLeast(it[1]).coerceAtMost(it[2]) }) { it[0] + it[1] + Op.MAX + it[2] + Op.MIN },
            // The player's choice takes: otherwise, then, condition.
            "<" to 2 to Function({ truth(it[0] < it[1]) }) { floatArrayOf(0f, 1f) + it[1] + it[0] + Op.SUB + Op.IFELSE },
            ">" to 2 to Function({ truth(it[0] > it[1]) }) { floatArrayOf(0f, 1f) + it[0] + it[1] + Op.SUB + Op.IFELSE },
            "<=" to 2 to Function({ truth(it[0] <= it[1]) }) { floatArrayOf(1f, 0f) + it[0] + it[1] + Op.SUB + Op.IFELSE },
            ">=" to 2 to Function({ truth(it[0] >= it[1]) }) { floatArrayOf(1f, 0f) + it[1] + it[0] + Op.SUB + Op.IFELSE },
            "==" to 2 to Function({ truth(it[0] == it[1]) }) { floatArrayOf(1f, 0f) + it[0] + it[1] + Op.SUB + Op.ABS + 1e-4f + Op.SUB + Op.IFELSE },
            "!=" to 2 to Function({ truth(it[0] != it[1]) }) { floatArrayOf(0f, 1f) + it[0] + it[1] + Op.SUB + Op.ABS + 1e-4f + Op.SUB + Op.IFELSE },
            "&&" to 2 to Function({ truth(it[0] > 0 && it[1] > 0) }) { floatArrayOf(0f, 1f) + it[0] + it[1] + Op.MIN + Op.IFELSE },
            "||" to 2 to Function({ truth(it[0] > 0 || it[1] > 0) }) { floatArrayOf(0f, 1f) + it[0] + it[1] + Op.MAX + Op.IFELSE },
            "!" to 1 to Function({ truth(it[0] <= 0) }) { floatArrayOf(1f, 0f) + it[0] + Op.IFELSE },
        )
    }
}
