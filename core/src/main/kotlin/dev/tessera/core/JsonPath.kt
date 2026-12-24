package dev.tessera.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/** Thrown when a path or binding cannot be parsed. The message is shown to the template author. */
class BindingSyntaxException(message: String) : IllegalArgumentException(message)

/**
 * The part of JSONPath a widget needs: names, indexes, wildcards and slices.
 * Filters and recursive descent are rejected with a message rather than silently ignored.
 */
class JsonPath private constructor(
    private val segments: List<Segment>,
    /** Where the path stops in the text it was read from. */
    internal val end: Int,
) {
    /** Holds a null where an item lacks the value, so that two lists taken from the same rows still line up. */
    fun select(root: JsonElement): List<JsonElement> =
        segments.fold(listOf(root)) { nodes, segment -> nodes.flatMap(segment::select) }

    private sealed interface Segment {
        fun select(node: JsonElement): List<JsonElement>
    }

    private data class Name(val name: String) : Segment {
        override fun select(node: JsonElement) = listOf((node as? JsonObject)?.get(name) ?: JsonNull)
    }

    private data class Index(val index: Int) : Segment {
        override fun select(node: JsonElement): List<JsonElement> {
            val array = node as? JsonArray ?: return listOf(JsonNull)
            return listOf(array.getOrNull(if (index < 0) array.size + index else index) ?: JsonNull)
        }
    }

    private data object Wildcard : Segment {
        override fun select(node: JsonElement) = when (node) {
            is JsonArray -> node
            is JsonObject -> node.values.toList()
            else -> emptyList()
        }
    }

    private data class Slice(val from: Int?, val to: Int?) : Segment {
        override fun select(node: JsonElement): List<JsonElement> {
            val array = node as? JsonArray ?: return emptyList()
            fun resolve(i: Int) = (if (i < 0) array.size + i else i).coerceIn(0, array.size)
            val start = resolve(from ?: 0)
            val end = resolve(to ?: array.size)
            return if (start < end) array.subList(start, end) else emptyList()
        }
    }

    companion object {
        /** Parses the part after the root, such as `.data.prices[0]`. An empty string selects the root. */
        fun parse(path: String): JsonPath = read(path, 0).also {
            if (it.end < path.length) fail("Unexpected '${path[it.end]}' in \"$path\"")
        }

        /** Reads as far as the path goes. What follows, such as a space or `*`, belongs to the expression around it. */
        internal fun read(text: String, from: Int): JsonPath {
            val segments = mutableListOf<Segment>()
            var i = from
            while (i < text.length) {
                when (text[i]) {
                    '.' -> {
                        i++
                        if (text.getOrNull(i) == '.') fail("'..' is not supported in \"$text\"")
                        if (text.getOrNull(i) == '*') {
                            segments += Wildcard
                            i++
                        } else {
                            val start = i
                            while (i < text.length && text[i].isNameChar()) i++
                            if (i == start) fail("Expected a name after '.' in \"$text\"")
                            segments += Name(text.substring(start, i))
                        }
                    }
                    '[' -> {
                        val end = closingBracket(text, i)
                        segments += bracket(text.substring(i + 1, end).trim(), text)
                        i = end + 1
                    }
                    else -> break
                }
            }
            return JsonPath(segments, i)
        }

        private fun closingBracket(path: String, open: Int): Int {
            var quote: Char? = null
            for (i in open + 1 until path.length) {
                val c = path[i]
                when {
                    quote != null -> if (c == quote) quote = null
                    c == '\'' || c == '"' -> quote = c
                    c == ']' -> return i
                }
            }
            fail("Missing ']' in \"$path\"")
        }

        private fun bracket(body: String, path: String): Segment = when {
            body == "*" -> Wildcard
            body.length >= 2 && body.first() == body.last() && body.first() in "'\"" ->
                Name(body.substring(1, body.length - 1))
            body.startsWith("?") -> fail("Filters are not supported in \"$path\"")
            body.count { it == ':' } == 1 -> {
                val (from, to) = body.split(':').map { it.trim() }
                Slice(from.toIndexOrNull(path), to.toIndexOrNull(path))
            }
            else -> Index(body.toIntOrNull() ?: fail("\"$body\" is not an index in \"$path\". Quote it if it is a name"))
        }

        private fun String.toIndexOrNull(path: String): Int? =
            if (isEmpty()) null else toIntOrNull() ?: fail("\"$this\" is not an index in \"$path\"")

        private fun Char.isNameChar() = isLetterOrDigit() || this == '_' || this == '-'
    }
}

internal fun fail(message: String): Nothing = throw BindingSyntaxException(message)
