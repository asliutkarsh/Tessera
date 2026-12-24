package dev.tessera.core.motion

/** Text broken into lines, and the size at which they fit. */
internal class Fitted(val lines: List<String>, val size: Float)

/** Makes text fit into a width: over several lines, then a little smaller, and only then with something left out. */
internal class Fit(private val ruler: TextRuler, private val weight: Int, private val font: Font, private val italic: Boolean) {
    fun into(text: String, size: Float, width: Float, lines: Int): Fitted {
        var smaller = size
        repeat(STEPS) {
            val rows = wrap(text, smaller, width)
            if (rows.size <= lines && rows.all { width(it, smaller) <= width }) return Fitted(rows, smaller)
            smaller -= size * SMALLEST_CUT / STEPS
        }
        val rows = wrap(text, smaller, width)
        val kept = rows.take(lines).toMutableList()
        if (rows.size > lines) kept[lines - 1] = kept[lines - 1] + " " + rows[lines]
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
        var end = text.length
        while (end > 1 && width(text.take(end).trimEnd() + "…", size) > width) end--
        return text.take(end).trimEnd() + "…"
    }

    private companion object {
        const val STEPS = 5
        const val SMALLEST_CUT = 0.3f
    }
}
