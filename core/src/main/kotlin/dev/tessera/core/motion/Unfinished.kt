package dev.tessera.core.motion

/** Makes a drawing of an answer that is still being written, so that the user can watch it being painted. */
object Unfinished {
    /**
     * The JSON up to the last shape that is complete, with everything closed. Null as long as there is no shape.
     * [text] may have words before the JSON.
     */
    fun close(text: String): String? {
        val start = START.find(text)?.range?.first ?: return null
        val open = ArrayDeque<Char>()
        var isInString = false
        var end = -1
        var closing = ""
        var i = start
        while (i < text.length) {
            when (val char = text[i]) {
                '\\' -> if (isInString) i++
                '"' -> isInString = !isInString
                '{', '[' -> if (!isInString) open.addLast(if (char == '{') '}' else ']')
                '}', ']' -> if (!isInString) {
                    if (open.removeLastOrNull() != char) return null
                    if (open.isEmpty()) return text.substring(start, i + 1)
                    // An object in a list: most of the time a shape. Half a gradient or half a formula would only look wrong.
                    if (char == '}' && open.last() == ']') {
                        end = i + 1
                        closing = open.reversed().joinToString("")
                    }
                }
            }
            i++
        }
        return if (end < 0) null else text.substring(start, end) + closing
    }

    private val START = Regex("""\{\s*"""")
}
