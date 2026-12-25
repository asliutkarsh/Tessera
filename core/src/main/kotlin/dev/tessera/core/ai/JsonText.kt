package dev.tessera.core.ai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val MAX_TEXT = 100

/** The least room a field gets. When an object has more fields than fit, the last ones are left out. */
private const val MIN_ROOM = 24

/** Far deeper than a widget reads. What is below is left out, because printing it would need a deep stack. */
private const val MAX_LEVELS = 20

/**
 * Enough of a response to show its shape: two items of every list, and texts of up to 100 characters. The [room]
 * is shared out evenly, so that one large part cannot push out what comes after it. The result is about that long.
 */
internal fun shorten(node: JsonElement, room: Int, levels: Int = MAX_LEVELS): JsonElement = when (node) {
    is JsonNull -> node
    is JsonPrimitive -> {
        val length = room.coerceIn(MIN_ROOM, MAX_TEXT)
        if (node.content.length <= length) node else JsonPrimitive(node.content.take(length - 1) + "…")
    }
    is JsonArray -> {
        val items = if (levels == 0) emptyList() else node.take(2)
        JsonArray(items.map { shorten(it, room / items.size - 2, levels - 1) })
    }
    is JsonObject -> {
        var left = room
        val entries = if (levels == 0) emptyList() else node.entries.take((room / MIN_ROOM).coerceAtLeast(0))
        val short = LinkedHashMap<String, JsonElement>()
        for ((index, entry) in entries.withIndex()) {
            if (left <= 0) break
            val value = shorten(entry.value, left / (entries.size - index) - entry.key.length - 4, levels - 1)
            short[entry.key] = value
            left -= entry.key.length + 4 + value.toString().length
        }
        JsonObject(short)
    }
}

private val OBJECT_START = Regex("""\{\s*"""")

/** Each start means reading the rest of the text once more, and a broken template has many. */
private const val MAX_STARTS = 200

/** The first complete object with a [key], or else what looks most like an attempt at one, so that its mistakes can be pointed out. */
internal fun findObject(text: String, key: String): String? {
    val starts = OBJECT_START.findAll(text).map { it.range.first }.take(MAX_STARTS).toList()
    starts.forEach { start ->
        val end = closingBrace(text, start) ?: return@forEach
        val candidate = text.substring(start, end + 1)
        if (parseOrNull(candidate).at(key) != null) return candidate
    }
    val first = starts.firstOrNull() ?: return null
    val last = text.lastIndexOf('}')
    return if (last > first) text.substring(first, last + 1) else text.substring(first).trim()
}

/** All complete objects that are [wanted], wherever they are in the [text], but none from inside another one of them. */
internal fun findObjects(text: String, wanted: (JsonElement?) -> Boolean): List<String> {
    val found = mutableListOf<String>()
    var end = -1
    for (start in OBJECT_START.findAll(text).map { it.range.first }.take(MAX_STARTS * 5)) {
        if (start <= end) continue
        val last = closingBrace(text, start) ?: continue
        val candidate = text.substring(start, last + 1)
        if (!wanted(parseOrNull(candidate))) continue
        found += candidate
        end = last
    }
    return found
}

private fun closingBrace(text: String, start: Int): Int? {
    var depth = 0
    var isInString = false
    var i = start
    while (i < text.length) {
        when (text[i]) {
            '\\' -> if (isInString) i++
            '"' -> isInString = !isInString
            '{' -> if (!isInString) depth++
            '}' -> if (!isInString && --depth == 0) return i
        }
        i++
    }
    return null
}
