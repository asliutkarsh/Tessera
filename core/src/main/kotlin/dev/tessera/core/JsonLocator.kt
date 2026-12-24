package dev.tessera.core

/** Finds which line of a document a path such as `layout.cards[1].value` is on. */
internal class JsonLocator(private val json: String) {
    private val offsets = mutableMapOf<String, Int>()
    private var i = 0

    init {
        // Only ever used on text that already parsed, but a bad index must not crash the editor.
        runCatching { value("") }
    }

    /** The line of [path], or of its closest parent when it is absent, as for a missing field. */
    fun line(path: String): Int? {
        var current = path
        while (current.isNotEmpty()) {
            offsets[current]?.let { return lineAt(json, it) }
            current = current.substring(0, maxOf(current.lastIndexOf('.'), current.lastIndexOf('['), 0))
        }
        return null
    }

    private fun value(path: String) {
        skipSpace()
        when (json[i]) {
            '{' -> members('}') {
                val at = i
                val key = string()
                skipSpace()
                i++ // ':'
                val child = if (path.isEmpty()) key else "$path.$key"
                offsets[child] = at
                value(child)
            }
            '[' -> {
                var index = 0
                members(']') {
                    val child = "$path[${index++}]"
                    offsets[child] = i
                    value(child)
                }
            }
            '"' -> string()
            else -> while (i < json.length && json[i] !in ",]} \n\r\t") i++
        }
    }

    private fun members(close: Char, member: () -> Unit) {
        i++
        skipSpace()
        while (json[i] != close) {
            member()
            skipSpace()
            if (json[i] == ',') i++
            skipSpace()
        }
        i++
    }

    private fun string(): String {
        val start = ++i
        while (json[i] != '"') i += if (json[i] == '\\') 2 else 1
        return json.substring(start, i++)
    }

    private fun skipSpace() {
        while (i < json.length && json[i].isWhitespace()) i++
    }

    companion object {
        fun lineAt(text: String, offset: Int): Int =
            text.substring(0, offset.coerceIn(0, text.length)).count { it == '\n' } + 1
    }
}
