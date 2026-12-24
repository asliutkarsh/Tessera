package dev.tessera.core.motion

/** The beginning of a text. An emoji takes two characters, and half of one cannot be shown. */
internal fun String.cut(length: Int): String = take(if (length in 1 until this.length && this[length - 1].isHighSurrogate()) length - 1 else length)

/** Text broken into lines, and the size at which they fit. */
internal class Fitted(val lines: List<String>, val size: Float)

/**
 * Makes text fit into a width: over several lines, then a little smaller, and only then with something left out.
 * Nothing is left out of a number, because "1,5…" looks like another one. It gets as small as it has to.
 */
internal class Fit(private val ruler: TextRuler, private val weight: Int, private val font: Font, private val italic: Boolean) {
    fun into(text: String, size: Float, width: Float, lines: Int): Fitted {
        var smaller = size
        repeat(STEPS) {
            val rows = wrap(text, smaller, width)
            if (rows.size <= lines && rows.all { width(it, smaller) <= width }) return Fitted(rows, smaller)
            smaller -= size * SMALLEST_CUT / STEPS
        }
        if (width > 0 && text.any(Char::isDigit) && text.none { it.isLetter() || it == '\n' }) {
            return Fitted(listOf(text), smaller * width / width(text, smaller))
        }
        val rows = wrap(text, smaller, width)
        val kept = rows.take(lines).toMutableList()
        if (rows.size > lines) kept[lines - 1] = rows.drop(lines - 1).joinToString(" ")
        return Fitted(kept.map { shorten(it, smaller, width) }, smaller)
    }

    private fun width(text: String, size: Float) = ruler.width(text, size, weight, font, italic)

    private fun wrap(text: String, size: Float, width: Float): List<String> = text.split('\n').flatMap { paragraph ->
        val rows = mutableListOf<String>()
        var row = ""
        paragraph.split(' ').filter { it.isNotEmpty() }.forEach { word ->
            val longer = if (row.isEmpty()) word else "$row $word"
            if (row.isNotEmpty() && width(longer, size) > width) {
                rows += row
                row = word
            } else {
                row = longer
            }
        }
        rows + row
    }

    private fun shorten(text: String, size: Float, width: Float): String {
        if (width(text, size) <= width) return text
        fun cut(end: Int) = text.cut(end).trimEnd() + "…"
        // Measuring takes time, so the longest part that fits is not looked for letter by letter.
        var fits = 1
        var tooLong = text.length
        while (tooLong - fits > 1) {
            val middle = (fits + tooLong) / 2
            if (width(cut(middle), size) <= width) fits = middle else tooLong = middle
        }
        return cut(beforeNumber(text, fits))
    }

    /** Not in the middle of a number. */
    private fun beforeNumber(text: String, end: Int): Int {
        if (end >= text.length || !text[end - 1].isPartOfNumber() || !text[end].isPartOfNumber()) return end
        var start = end
        while (start > 0 && text[start - 1].isPartOfNumber()) start--
        return if (start > 0) start else end
    }

    private fun Char.isPartOfNumber() = isDigit() || this in ".,:"

    private companion object {
        const val STEPS = 5
        const val SMALLEST_CUT = 0.3f
    }
}
