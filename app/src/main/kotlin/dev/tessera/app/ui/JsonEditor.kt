package dev.tessera.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Long lines wrap, so a line number alone is hard to follow. [errorLine] is marked in the text as well. */
@Composable
fun JsonEditor(json: String, onChange: (String) -> Unit, errorLine: Int?, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val highlight = remember(scheme, errorLine) {
        JsonHighlight(
            key = SpanStyle(color = scheme.tertiary),
            string = SpanStyle(color = scheme.onSurface),
            binding = SpanStyle(color = scheme.primary),
            literal = SpanStyle(color = scheme.onSurfaceVariant),
            error = SpanStyle(background = scheme.error.copy(alpha = 0.28f)),
            errorLine = errorLine,
        )
    }
    BasicTextField(
        value = json,
        onValueChange = onChange,
        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp, color = scheme.onSurfaceVariant),
        cursorBrush = SolidColor(scheme.primary),
        visualTransformation = highlight,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            // Keeps keyboards from replacing straight quotes with curly ones.
            keyboardType = KeyboardType.Ascii,
        ),
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(scheme.surfaceContainer)
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .fillMaxSize()
            .semantics { contentDescription = "Template JSON" },
    )
}

/** Colours the text without changing it, so offsets map one to one. */
internal class JsonHighlight(
    private val key: SpanStyle,
    private val string: SpanStyle,
    private val binding: SpanStyle,
    private val literal: SpanStyle,
    private val error: SpanStyle,
    private val errorLine: Int?,
) : VisualTransformation {

    override fun filter(text: AnnotatedString): TransformedText {
        val styled = AnnotatedString.Builder(text.text).apply {
            var expressionAt = -1
            TOKEN.findAll(text.text).forEach { token ->
                val start = token.range.first
                val content = token.groups[1]
                when {
                    content == null -> addStyle(literal, start, token.range.last + 1)
                    token.groups[2] != null -> {
                        addStyle(key, start, start + content.value.length)
                        if (content.value in EXPRESSION_KEYS) expressionAt = text.text.nextNonBlank(token.range.last + 1)
                    }
                    else -> {
                        val end = start + content.value.length
                        addStyle(string, start, end)
                        if (start == expressionAt) addStyle(binding, start + 1, end - 1)
                        else BINDING.findAll(content.value).forEach {
                            addStyle(binding, start + it.range.first, start + it.range.last + 1)
                        }
                    }
                }
            }
            errorLine?.let { line -> lineRange(text.text, line)?.let { addStyle(error, it.first, it.last + 1) } }
        }.toAnnotatedString()
        return TransformedText(styled, OffsetMapping.Identity)
    }

    /** The text of a line without its indentation, or null when there is nothing on it to mark. */
    private fun lineRange(text: String, line: Int): IntRange? {
        var start = 0
        repeat(line - 1) {
            start = text.indexOf('\n', start) + 1
            if (start == 0) return null
        }
        val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
        while (start < end && text[start].isWhitespace()) start++
        return (start until end).takeUnless { it.isEmpty() }
    }

    private fun String.nextNonBlank(from: Int): Int {
        var i = from
        while (i < length && this[i].isWhitespace()) i++
        return i
    }

    private companion object {
        val TOKEN = Regex("""("(?:\\.|[^"\\\n])*")(\s*:)?|-?\d[\d.eE+-]*|true|false|null""")

        /** Text in quotes can hold braces of its own. A double quote inside a JSON string has a backslash before it. */
        val BINDING = Regex("""\{\{(?:'[^']*'|\\"(?:(?!\\").)*\\"|(?!\}\})[^'])*+\}\}""")

        /** What stands after these is one expression, without braces around it. */
        val EXPRESSION_KEYS = setOf("\"items\"", "\"when\"", "\"values\"", "\"track\"")
    }
}
