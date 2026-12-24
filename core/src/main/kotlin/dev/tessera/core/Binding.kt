package dev.tessera.core

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** What the last successful fetch of a source returned. */
data class SourceSnapshot(val data: JsonElement, val fetchedAt: Long)

/** A string with `{{ expression }}` holes in it. */
internal class BoundText private constructor(
    /** Each is a String or an [Expression]. */
    val parts: List<Any>,
) {
    val expressions: List<Expression> get() = parts.filterIsInstance<Expression>()

    fun render(scope: Scope, format: FormatContext): String = parts.joinToString("") { part ->
        if (part is Expression) part.text(scope, format) ?: MISSING else part as String
    }

    /** Like [render], but null when any binding in the text has no value. */
    fun renderOrNull(scope: Scope, format: FormatContext): String? {
        val values = parts.map { part ->
            if (part is Expression) part.text(scope, format) ?: return null else part as String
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

/** A third has more digits than anyone wants to read. This is for calculated numbers: data is shown as it came. */
internal fun JsonElement.shortened(): JsonElement {
    val number = toNumber()
    if (number == null || number.scale() <= SHOWN_DIGITS) return this
    val rounded = if (number.abs() < BigDecimal.ONE) number.round(MathContext(SHOWN_DIGITS)) else number.setScale(SHOWN_DIGITS, RoundingMode.HALF_UP)
    return JsonPrimitive(rounded.stripTrailingZeros().toPlainString())
}

private const val SHOWN_DIGITS = 6

internal fun List<JsonElement>.toDisplayText(): String? =
    items().ifEmpty { null }?.joinToString { it.toDisplayText() }
