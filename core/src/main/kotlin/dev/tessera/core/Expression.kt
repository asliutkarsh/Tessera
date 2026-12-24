package dev.tessera.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal

/** What an expression can read. */
internal class Scope(
    val sources: Map<String, SourceSnapshot>,
    val soleSource: String?,
    val item: JsonElement? = null,
    val failed: Set<String> = emptySet(),
)

/**
 * `$btc.price * $me.units | currency:USD`: values and operators, then any number of filters.
 *
 * A value is a number, a quoted text, `true`, `false` or a root followed by a JSONPath. Roots are `$name` for a source,
 * `$` when the template has exactly one source, and `@` for the current row of a list. `$name@updated` is the time of
 * the last successful fetch, and `$name@failed` tells whether the last fetch did not work.
 */
internal class Expression private constructor(private val node: Node) {
    sealed interface Root
    data object ItemRoot : Root

    /** [name] is null for a bare `$`. */
    data class SourceRoot(val name: String?, val property: Property = Property.DATA) : Root
    enum class Property { DATA, UPDATED, FAILED }

    /** Everything the expression reads, wherever in it. */
    val roots: List<Root> = buildList {
        fun visit(node: Node) {
            if (node is Path) add(node.root)
            node.children.forEach(::visit)
        }
        visit(node)
    }

    /** Where the value comes from, when it is not calculated, joined or chosen but only filtered. */
    val direct: Root? get() = ((node as? Filtered)?.input ?: node).let { it as? Path }?.root

    /** An empty list when the value is missing. */
    fun evaluate(scope: Scope, format: FormatContext): List<JsonElement> = node.evaluate(scope, format).withoutGaps()

    /** The value as it stands on a card, or null when it is missing. */
    fun text(scope: Scope, format: FormatContext): String? = evaluate(scope, format).let { values ->
        if (node is Path || node is Filtered) values else values.map(JsonElement::shortened)
    }.toDisplayText()

    /** Whether the condition holds, for a list whether it holds for any item, or null when the value is missing. */
    fun test(scope: Scope, format: FormatContext): Boolean? =
        evaluate(scope, format).items().mapNotNull { it.isTrue() }.let { tests -> if (tests.isEmpty()) null else true in tests }

    companion object {
        fun parse(text: String) = Expression(ExpressionParser(text).parse())
    }
}

/** A single array counts as the list of its items, so `$todos` and `$todos[*]` do the same. */
internal fun List<JsonElement>.items(): List<JsonElement> = (singleOrNull() as? JsonArray) ?: this

private fun List<JsonElement>.withoutGaps() = filterNot { it is JsonNull }

/** For operators, which see a missing value as one null. */
private fun List<JsonElement>.operand(): List<JsonElement> = items().ifEmpty { listOf(JsonNull) }

/** One value goes with every item of a list. Lists of different lengths have nothing to do with each other. */
private fun List<JsonElement>.spread(count: Int): List<JsonElement> = when (size) {
    count -> this
    1 -> List(count) { first() }
    else -> List(count) { JsonNull }
}

/** Null when the value is missing. */
private fun JsonElement.isTrue(): Boolean? = when {
    this is JsonNull -> null
    this !is JsonPrimitive || content == "true" -> true
    content == "false" -> false
    else -> toNumber()?.let { it.signum() != 0 } ?: content.isNotEmpty()
}

/** Evaluates to a list in which a null marks an item without a value. */
private sealed interface Node {
    val children: List<Node>
    fun evaluate(scope: Scope, format: FormatContext): List<JsonElement>
}

private class Literal(val value: JsonPrimitive) : Node {
    override val children get() = emptyList<Node>()
    override fun evaluate(scope: Scope, format: FormatContext) = listOf(value)
}

private class Path(val root: Expression.Root, val path: JsonPath) : Node {
    override val children get() = emptyList<Node>()

    override fun evaluate(scope: Scope, format: FormatContext): List<JsonElement> {
        val node = when (root) {
            Expression.ItemRoot -> scope.item
            is Expression.SourceRoot -> {
                val name = root.name ?: scope.soleSource
                when (root.property) {
                    Expression.Property.DATA -> scope.sources[name]?.data
                    Expression.Property.UPDATED -> scope.sources[name]?.let { JsonPrimitive(it.fetchedAt) }
                    Expression.Property.FAILED -> JsonPrimitive(name in scope.failed)
                }
            }
        }
        return node?.let(path::select).orEmpty()
    }
}

private class Filtered(val input: Node, val filters: List<Pair<Filter, String?>>) : Node {
    override val children get() = listOf(input)

    override fun evaluate(scope: Scope, format: FormatContext) =
        filters.fold(input.evaluate(scope, format)) { nodes, (filter, arg) -> filter.apply(nodes.withoutGaps(), arg, format) }
}

private class Negative(val operand: Node) : Node {
    override val children get() = listOf(operand)

    override fun evaluate(scope: Scope, format: FormatContext) =
        operand.evaluate(scope, format).operand().map { it.toNumber()?.negate()?.toNode() ?: JsonNull }.allOrNothing()
}

private class Not(val operand: Node) : Node {
    override val children get() = listOf(operand)

    override fun evaluate(scope: Scope, format: FormatContext) =
        operand.evaluate(scope, format).operand().map { it.isTrue().let { test -> JsonPrimitive(test?.not()) } }
}

/** `a - b + c`: operators of the same rank, from left to right. A flat list, as a long sum must not need a deep stack. */
private class Chain(val first: Node, val rest: List<Pair<Operator, Node>>) : Node {
    override val children get() = listOf(first) + rest.map { it.second }

    override fun evaluate(scope: Scope, format: FormatContext) =
        rest.fold(first.evaluate(scope, format)) { left, (operator, node) ->
            val a = left.operand()
            val b = node.evaluate(scope, format).operand()
            val count = maxOf(a.size, b.size)
            val result = a.spread(count).zip(b.spread(count), operator.apply)
            if (operator.calculates) result.allOrNothing() else result
        }
}

/** A total that leaves out what could not be calculated would look right and be wrong. */
private fun List<JsonElement>.allOrNothing() = if (any { it is JsonNull }) emptyList() else this

private class Choice(val condition: Node, val then: Node, val otherwise: Node) : Node {
    override val children get() = listOf(condition, then, otherwise)

    override fun evaluate(scope: Scope, format: FormatContext): List<JsonElement> {
        val tests = condition.evaluate(scope, format).operand().map { it.isTrue() }
        if (tests.size == 1) return when (tests.single()) {
            true -> then.evaluate(scope, format)
            false -> otherwise.evaluate(scope, format)
            null -> emptyList()
        }
        val yes = then.evaluate(scope, format).operand().spread(tests.size)
        val no = otherwise.evaluate(scope, format).operand().spread(tests.size)
        return tests.mapIndexed { i, test -> if (test == null) JsonNull else if (test) yes[i] else no[i] }
    }
}

private enum class Operator(
    val symbol: String,
    val calculates: Boolean = false,
    /** Gives null when a value is missing. */
    val apply: (JsonElement, JsonElement) -> JsonElement,
) {
    // One known side can be enough: nothing that is missing makes `false && …` true.
    OR("||", apply = { a, b -> either(a.isTrue(), b.isTrue(), decisive = true) }),
    AND("&&", apply = { a, b -> either(a.isTrue(), b.isTrue(), decisive = false) }),
    EQUAL("==", apply = { a, b -> JsonPrimitive(same(a, b)) }),
    NOT_EQUAL("!=", apply = { a, b -> JsonPrimitive(same(a, b)?.not()) }),
    AT_MOST("<=", apply = { a, b -> JsonPrimitive(compare(a, b)?.let { it <= 0 }) }),
    LESS("<", apply = { a, b -> JsonPrimitive(compare(a, b)?.let { it < 0 }) }),
    AT_LEAST(">=", apply = { a, b -> JsonPrimitive(compare(a, b)?.let { it >= 0 }) }),
    MORE(">", apply = { a, b -> JsonPrimitive(compare(a, b)?.let { it > 0 }) }),
    PLUS("+", true, ::plus),
    MINUS("-", true, calculate { a, b -> a.subtract(b, PRECISION) }),
    TIMES("*", true, calculate { a, b -> a.multiply(b, PRECISION) }),
    DIVIDE("/", true, calculate { a, b -> if (b.signum() == 0) null else a.divide(b, PRECISION) }),
    REMAINDER("%", true, calculate { a, b -> if (b.signum() == 0) null else a.remainder(b) }),
    ;

    companion object {
        /** Those that bind most loosely come first. */
        val RANKS = listOf(
            listOf(OR),
            listOf(AND),
            listOf(EQUAL, NOT_EQUAL),
            // `<=` before `<`, which it starts with.
            listOf(AT_MOST, LESS, AT_LEAST, MORE),
            listOf(PLUS, MINUS),
            listOf(TIMES, DIVIDE, REMAINDER),
        )
    }
}

private fun either(a: Boolean?, b: Boolean?, decisive: Boolean): JsonElement = JsonPrimitive(
    if (a == decisive || b == decisive) decisive else if (a == null || b == null) null else !decisive,
)

private fun same(a: JsonElement, b: JsonElement): Boolean? {
    if (a is JsonNull || b is JsonNull) return null
    val x = a.toNumber()
    val y = b.toNumber()
    return when {
        x != null && y != null -> x.compareTo(y) == 0
        // An API may send true or "true".
        a is JsonPrimitive && b is JsonPrimitive -> a.content == b.content
        else -> a == b
    }
}

/** Numbers by size and texts by their letters, which also suits ISO dates. Null when there is no order between them. */
private fun compare(a: JsonElement, b: JsonElement): Int? {
    if (a !is JsonPrimitive || b !is JsonPrimitive || a is JsonNull || b is JsonNull) return null
    val x = a.toNumber()
    val y = b.toNumber()
    return when {
        x != null && y != null -> x.compareTo(y)
        x == null && y == null -> a.content.compareTo(b.content)
        else -> null
    }
}

private fun calculate(operation: (BigDecimal, BigDecimal) -> BigDecimal?) = { a: JsonElement, b: JsonElement ->
    val x = a.toNumber()
    val y = b.toNumber()
    if (x == null || y == null) JsonNull else operation(x, y)?.toNode() ?: JsonNull
}

private fun plus(a: JsonElement, b: JsonElement): JsonElement {
    if (a is JsonNull || b is JsonNull) return JsonNull
    val x = a.toNumber()
    val y = b.toNumber()
    return if (x != null && y != null) x.add(y, PRECISION).toNode()
    // Longer than any card can show. Joining a large response to itself could otherwise fill the memory.
    else JsonPrimitive((a.shortened().toDisplayText() + b.shortened().toDisplayText()).take(10_000))
}

/** Reads one expression by recursive descent. Every message goes to the person who writes the template. */
private class ExpressionParser(private val text: String) {
    private var i = 0
    private var depth = 0
    private var openBrackets = 0

    fun parse(): Node {
        if (text.isBlank()) fail("Empty binding")
        return filtered().also { if (!atEnd()) unexpected() }
    }

    private fun filtered(): Node {
        val value = ternary()
        val filters = mutableListOf<Pair<Filter, String?>>()
        while (take("|")) filters += filter()
        return if (filters.isEmpty()) value else Filtered(value, filters)
    }

    private fun ternary(): Node = nested {
        val condition = binary(0)
        if (!take("?")) return@nested condition
        val then = ternary()
        if (!take(":")) {
            if (at("|")) fail("Put brackets around a value with a filter inside a choice, such as (\$a | number), in \"$text\"")
            if (atEnd()) fail("A choice needs both values, such as \$a > 1 ? 'yes' : 'no', in \"$text\"")
            unexpected()
        }
        Choice(condition, then, ternary())
    }

    private fun binary(rank: Int): Node {
        if (rank == Operator.RANKS.size) return unary()
        val first = binary(rank + 1)
        val rest = mutableListOf<Pair<Operator, Node>>()
        while (true) {
            val operator = Operator.RANKS[rank].find { take(it.symbol) } ?: break
            rest += operator to binary(rank + 1)
        }
        return if (rest.isEmpty()) first else Chain(first, rest)
    }

    private fun unary(): Node = when {
        take("-") -> nested { Negative(unary()) }
        !at("!=") && take("!") -> nested { Not(unary()) }
        else -> primary()
    }

    private fun primary(): Node {
        if (atEnd()) fail("A value is missing at the end of \"$text\"")
        val c = text[i]
        return when {
            c == '(' -> {
                i++
                openBrackets++
                val inner = filtered()
                if (atEnd()) fail("Missing ')' in \"$text\"")
                if (!take(")")) unexpected()
                openBrackets--
                inner
            }
            c == '\'' || c == '"' -> {
                val end = text.indexOf(c, i + 1)
                if (end < 0) fail("Missing $c after a text in \"$text\"")
                Literal(JsonPrimitive(text.substring(i + 1, end))).also { i = end + 1 }
            }
            c in '0'..'9' -> {
                val number = NUMBER.matchAt(text, i)!!.value
                if (number.toNumber() == null) fail("$number is too large a number")
                i += number.length
                Literal(JsonPrimitive(number))
            }
            c == '$' || c == '@' -> path()
            else -> word()
        }
    }

    private fun path(): Node {
        val match = ROOT.matchAt(text, i)!!
        i = match.range.last + 1
        val name = match.groupValues[1].ifEmpty { null }
        val root = when (val property = match.groupValues[2]) {
            "" -> if (match.value.startsWith("@")) Expression.ItemRoot else Expression.SourceRoot(name)
            "updated" -> Expression.SourceRoot(name, Expression.Property.UPDATED)
            "failed" -> Expression.SourceRoot(name, Expression.Property.FAILED)
            else -> fail("\"@$property\" is not known. Use @updated or @failed after the name of a source")
        }
        return Path(root, JsonPath.read(text, i).also { i = it.end })
    }

    private fun word(): Node {
        val word = WORD.matchAt(text, i)?.value ?: unexpected()
        if (word == "secret") fail("Keys work only in the url and headers of a \"rest\" source")
        if (word != "true" && word != "false") {
            fail("\"${text.substring(i).trim()}\" must start with \$source, \$ or @. Put a text in quotes, such as 'up'")
        }
        i += word.length
        return Literal(JsonPrimitive(word == "true"))
    }

    private fun filter(): Pair<Filter, String?> {
        skipSpace()
        val name = FILTER_NAME.matchAt(text, i)?.value ?: fail("There is no filter after '|' in \"$text\"")
        i += name.length
        val filter = Filter.byName[name]
            ?: fail("Unknown filter \"$name\". Available: ${Filter.byName.keys.joinToString()}")
        val arg = if (take(":")) argument() else null
        if (!atEnd() && !at("|") && !at(")")) {
            fail("Put brackets around a value with filters to go on with it, such as (\$a | $name) > 1, in \"$text\"")
        }
        filter.check(arg)?.let { fail("$name: $it") }
        return filter to arg
    }

    /** Arguments are not expressions, so that `date:EEE, d MMM` and `default:not set` need no quotes. */
    private fun argument(): String {
        val start = i
        var quote: Char? = null
        var brackets = 0
        while (i < text.length) {
            val c = text[i]
            when {
                quote != null -> if (c == quote) quote = null
                c == '\'' || c == '"' -> quote = c
                c == '|' -> break
                c == '(' -> brackets++
                c == ')' -> if (brackets > 0) brackets-- else if (openBrackets > 0) break
            }
            i++
        }
        val arg = text.substring(start, i).trim()
        return if (arg.length >= 2 && arg.first() == arg.last() && arg.first() in "'\"") arg.substring(1, arg.length - 1) else arg
    }

    /** Templates come from strangers, and the phone has only so much stack. */
    private fun nested(parse: () -> Node): Node {
        if (++depth > MAX_DEPTH) fail("This expression has too many levels")
        return parse().also { depth-- }
    }

    private fun skipSpace() {
        while (i < text.length && text[i].isWhitespace()) i++
    }

    private fun atEnd(): Boolean {
        skipSpace()
        return i == text.length
    }

    private fun at(symbol: String): Boolean {
        skipSpace()
        return text.startsWith(symbol, i)
    }

    private fun take(symbol: String): Boolean = at(symbol).also { if (it) i += symbol.length }

    private fun unexpected(): Nothing {
        val rest = text.substring(i)
        fail(
            when {
                rest.startsWith("=") -> "Use == to compare, in \"$text\""
                rest.startsWith("&") -> "Use && for \"and\", in \"$text\""
                rest.startsWith(")") -> "There is a ')' too many in \"$text\""
                rest.startsWith(":") -> "There is a ':' without a '?' before it in \"$text\""
                else -> "Unexpected \"$rest\" in \"$text\""
            },
        )
    }

    private companion object {
        const val MAX_DEPTH = 64
        val ROOT = Regex("""\$([A-Za-z_][A-Za-z0-9_]*)?(?:@(\w+))?|@""")
        val NUMBER = Regex("""[0-9]+(\.[0-9]+)?([eE][+-]?[0-9]+)?""")
        val WORD = Regex("""[A-Za-z_][A-Za-z0-9_]*""")
        val FILTER_NAME = Regex("""[\w-]+""")
    }
}
