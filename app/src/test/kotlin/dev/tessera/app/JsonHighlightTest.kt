package dev.tessera.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import dev.tessera.app.ui.JsonHighlight
import org.junit.Assert.assertEquals
import org.junit.Test

class JsonHighlightTest {
    private val plain = SpanStyle()
    private val highlight = JsonHighlight(plain, plain, binding = SpanStyle(color = Color.Red), plain, plain, errorLine = null)

    private fun expressionsIn(json: String) =
        highlight.filter(AnnotatedString(json)).text.let { text ->
            text.spanStyles.filter { it.item.color == Color.Red }.map { text.text.substring(it.start, it.end) }
        }

    @Test fun `marks whole expressions, with braces and without`() {
        assertEquals(
            listOf("{{ \$a.b == '}}' ? 'Up' : \\\"}}\\\" }}", "{{ (\$a.high + 1) / 2 | number:1 }}"),
            expressionsIn("""{ "value": "Is {{ ${'$'}a.b == '}}' ? 'Up' : \"}}\" }} now {{ (${'$'}a.high + 1) / 2 | number:1 }}" }"""),
        )
        assertEquals(
            listOf("!\$a.ok && (\$a.x - 1) < 3", "\$a.prices[*][1]"),
            expressionsIn("""{ "when": "!${'$'}a.ok && (${'$'}a.x - 1) < 3", "chart": { "values":
                "${'$'}a.prices[*][1]" } }"""),
        )
    }

    @Test fun `leaves other text alone`() {
        assertEquals(emptyList<String>(), expressionsIn("""{ "label": "${'$'}100", "items": ["one", "two"], "text": "{{ not closed" }"""))
    }
}
