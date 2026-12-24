package dev.tessera.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/** What the last successful fetch of a source returned. */
data class SourceSnapshot(val data: JsonElement, val fetchedAt: Long)

/** Resolves the root of an expression to a node. */
internal class Scope(
    val sources: Map<String, SourceSnapshot>,
    val soleSource: String?,
    val item: JsonElement? = null,
)

/**
 * `$btc.data.price | currency:USD`: a root, a JSONPath, then any number of filters.
 *
 * Roots are `$name` for a source, `$` when the template has exactly one source, and `@` for the
 * current row of a list. `$name@updated` is the time of the last successful fetch.
 */
internal class Expression private constructor(
    val root: Root,
    private val path: JsonPath,
    private val filters: List<Pair<Filter, String?>>,
) {
    sealed interface Root
    data class SourceRoot(val name: String?) : Root
    data class UpdatedRoot(val name: String?) : Root
    data object ItemRoot : Root

    fun evaluate(scope: Scope, format: FormatContext): List<JsonElement> {
        fun snapshot(name: String?) = scope.sources[name ?: scope.soleSource]
        val node: JsonElement? = when (root) {
            is SourceRoot -> snapshot(root.name)?.data
            is UpdatedRoot -> snapshot(root.name)?.let { JsonPrimitive(it.fetchedAt) }
            ItemRoot -> scope.item
        }
        val selected = node?.let(path::select).orEmpty()
        return filters.fold(selected) { nodes, (filter, arg) -> filter.apply(nodes, arg, format) }
    }

    companion object {
        private val ROOT = Regex("""^(?:\$([A-Za-z_][A-Za-z0-9_]*)?(@updated\b)?|@(?!updated))""")

        fun parse(text: String): Expression {
            val parts = splitOutsideQuotes(text, '|')
            val source = parts.first().trim()
            if (source.isEmpty()) fail("Empty binding")
            val match = ROOT.find(source)
                ?: fail("\"$source\" must start with \$source, \$ or @")
            val name = match.groupValues[1].ifEmpty { null }
            val root = when {
                source.startsWith("@") -> ItemRoot
                match.groupValues[2].isNotEmpty() -> UpdatedRoot(name)
                else -> SourceRoot(name)
            }
            val filters = parts.drop(1).map { parseFilter(it.trim()) }
            return Expression(root, JsonPath.parse(source.substring(match.value.length)), filters)
        }

        private fun parseFilter(text: String): Pair<Filter, String?> {
            val name = text.substringBefore(':').trim()
            val arg = if (':' in text) text.substringAfter(':').trim().unquote() else null
            val filter = Filter.byName[name]
                ?: fail("Unknown filter \"$name\". Available: ${Filter.byName.keys.joinToString()}")
            filter.check(arg)?.let { fail("$name: $it") }
            return filter to arg
        }

        private fun String.unquote() =
            if (length >= 2 && first() == last() && first() in "'\"") substring(1, length - 1) else this
    }
}

/** A string with `{{ expression }}` holes in it. */
internal class BoundText private constructor(private val parts: List<Any>) {

    val expressions: List<Expression> get() = parts.filterIsInstance<Expression>()

    fun render(scope: Scope, format: FormatContext): String = parts.joinToString("") { part ->
        if (part is Expression) part.evaluate(scope, format).toDisplayText() ?: MISSING else part as String
    }

    /** Like [render], but null when any binding in the text has no value. */
    fun renderOrNull(scope: Scope, format: FormatContext): String? {
        val values = parts.map { part ->
            if (part is Expression) part.evaluate(scope, format).toDisplayText() ?: return null else part as String
        }
        return values.joinToString("")
    }

    companion object {
        const val MISSING = "—"

        fun parse(text: String): BoundText {
            val parts = mutableListOf<Any>()
            var i = 0
            while (true) {
                val open = text.indexOf("{{", i)
                if (open < 0) {
                    if (i < text.length) parts += text.substring(i)
                    return BoundText(parts)
                }
                if (open > i) parts += text.substring(i, open)
                val close = closingBraces(text, open + 2)
                if (close < 0) fail("Missing '}}' in \"$text\"")
                parts += Expression.parse(text.substring(open + 2, close))
                i = close + 2
            }
        }

        private fun closingBraces(text: String, from: Int): Int {
            var quote: Char? = null
            for (i in from until text.length) {
                val c = text[i]
                when {
                    quote != null -> if (c == quote) quote = null
                    c == '\'' || c == '"' -> quote = c
                    text.startsWith("}}", i) -> return i
                }
            }
            return -1
        }
    }
}

internal fun JsonElement.toDisplayText(): String = if (this is JsonPrimitive) content else toString()

private fun List<JsonElement>.toDisplayText(): String? {
    val flat = if (size == 1 && first() is JsonArray) first() as JsonArray else this
    return if (flat.isEmpty()) null else flat.joinToString { it.toDisplayText() }
}

private fun splitOutsideQuotes(text: String, separator: Char): List<String> {
    val parts = mutableListOf<String>()
    var quote: Char? = null
    var start = 0
    text.forEachIndexed { i, c ->
        when {
            quote != null -> if (c == quote) quote = null
            c == '\'' || c == '"' -> quote = c
            c == separator -> {
                parts += text.substring(start, i)
                start = i + 1
            }
        }
    }
    return parts + text.substring(start)
}
