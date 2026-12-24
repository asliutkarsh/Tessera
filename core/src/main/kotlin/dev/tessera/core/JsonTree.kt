package dev.tessera.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A place in a response, for a user who picks a value by tapping on it. [expression] is what selects it, such as
 * `$btc.data.price`. It is empty for a value that no path can reach, which can be shown but not picked.
 */
class JsonNode private constructor(
    val label: String,
    val expression: String,
    val value: JsonElement,
    /** Set when [value] is a list with one value from each item of an array, as `$coin.prices[*].usd` selects. */
    internal val isColumn: Boolean,
) {
    constructor(label: String, expression: String, value: JsonElement) : this(label, expression, value, isColumn = false)

    val isLeaf: Boolean
        get() = if (isColumn) (value as JsonArray).none { it.isBranch } else value is JsonPrimitive

    /** A leaf's text, or how many things are inside. */
    val summary: String
        get() = when {
            value is JsonNull -> "Empty"
            value is JsonPrimitive -> value.content.trim().replace(SPACES, " ").shorten(MAX_SUMMARY)
            value is JsonObject -> count(value.size, "field")
            isLeaf -> (value as JsonArray).take(4).joinToString { it.toDisplayText().shorten(MAX_SUMMARY / 4) }
            else -> count((value as JsonArray).size, "item")
        }

    /**
     * Read when a branch is opened, so a large response costs nothing up front. An array of objects or arrays starts
     * with a branch for every item together, which is how a chart gets its numbers. Only the first [MAX_CHILDREN] are listed.
     */
    val children: List<JsonNode> by lazy {
        when {
            isLeaf -> emptyList()
            isColumn -> columns((value as JsonArray).filter { it.isBranch })
            value is JsonObject -> value.entries.take(MAX_CHILDREN).map { (key, child) -> JsonNode(key, expression.member(key), child) }
            else -> {
                val items = value as JsonArray
                val every = JsonNode(EVERY_ITEM, expression.step("[*]"), items, isColumn = true).takeIf { items.size > 1 && !it.isLeaf }
                listOfNotNull(every) + items.take(MAX_CHILDREN).mapIndexed { i, child -> JsonNode("[$i]", expression.step("[$i]"), child) }
            }
        }
    }

    private fun columns(items: List<JsonElement>): List<JsonNode> {
        fun column(label: String, expression: String, value: (JsonElement) -> JsonElement?) =
            JsonNode(label, expression, JsonArray(items.mapNotNull(value).filterNot { it is JsonNull }), isColumn = true)
                .takeIf { (it.value as JsonArray).isNotEmpty() }
        val sample = items.take(ITEMS_TO_COMPARE)
        val keys = sample.filterIsInstance<JsonObject>().flatMap { it.keys }.distinct().take(MAX_CHILDREN)
        val size = sample.filterIsInstance<JsonArray>().maxOfOrNull { it.size } ?: 0
        return keys.mapNotNull { key -> column(key, expression.member(key)) { (it as? JsonObject)?.get(key) } } +
            (0 until minOf(size, MAX_CHILDREN)).mapNotNull { i -> column("[$i]", expression.step("[$i]")) { (it as? JsonArray)?.getOrNull(i) } }
    }

    companion object {
        const val MAX_CHILDREN = 100
        internal const val EVERY_ITEM = "Every item"
        internal const val ITEMS_TO_COMPARE = 10
        private const val MAX_SUMMARY = 120
        private val SPACES = Regex("\\s+")
        private val PLAIN_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")

        fun root(source: String, data: JsonElement): JsonNode = JsonNode(source, "$$source", data)

        /** The path to a member. Paths have no way to escape a quote, so a name with both kinds in it is out of reach. */
        internal fun String.member(key: String): String = when {
            key.matches(PLAIN_NAME) -> step(".$key")
            '\'' !in key -> step("['$key']")
            '"' !in key -> step("[\"$key\"]")
            else -> ""
        }

        private fun String.step(path: String) = if (isEmpty()) "" else this + path

        private val JsonElement.isBranch get() = this !is JsonPrimitive
        private fun count(size: Int, thing: String) = if (size == 1) "1 $thing" else "$size ${thing}s"
        private fun String.shorten(length: Int) = if (this.length <= length) this else take(length - 1).trimEnd() + "…"
    }
}

/** Where a picked value can go. */
enum class Slot { VALUE, LABEL, CAPTION, DELTA, PROGRESS, CHART, TRACK, LIST }

/** Far more than any API uses. */
private const val MAX_LEVELS = 100

/**
 * Whether [json] should not even be parsed. The parser, and everything that walks what it returns, needs some stack for
 * every level, so a few thousand opening brackets in a row would crash the app.
 */
internal fun isNestedTooDeep(json: String): Boolean {
    var levels = 0
    var isQuoted = false
    var i = 0
    while (i < json.length) {
        when (json[i]) {
            '\\' -> i++
            '"' -> isQuoted = !isQuoted
            '[', '{' -> if (!isQuoted && ++levels > MAX_LEVELS) return true
            ']', '}' -> if (!isQuoted) levels--
        }
        i++
    }
    return false
}
