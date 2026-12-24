package dev.tessera.app.widget

import android.content.Context
import android.graphics.Typeface
import android.text.BidiFormatter
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.tessera.core.FontChoice
import dev.tessera.core.Theme
import dev.tessera.core.WeightChoice
import java.util.Locale

/** What the cards need to know about the widget they are in. */
internal class Style(context: Context, theme: Theme, val colors: Palette, val interactive: Boolean) {
    val density = context.resources.displayMetrics.density
    val locale: Locale = context.resources.configuration.locales[0]
    private val fontScale = context.resources.configuration.fontScale
    private val family = when (theme.font) {
        FontChoice.SANS -> "sans-serif"
        FontChoice.MONO -> "monospace"
        FontChoice.SERIF -> "serif"
    }
    // Setting a family drops a medium weight, except where the medium weight is a family of its own.
    private val strongFamily = if (theme.font == FontChoice.SANS && theme.weight == WeightChoice.MEDIUM) "sans-serif-medium" else family
    private val weight = if (theme.weight == WeightChoice.BOLD) FontWeight.Bold else FontWeight.Normal

    /** Small enough that the label stays inside its button at the largest text size. */
    val buttonSize = minOf(13f, 24f / fontScale).sp

    private val paint = TextPaint().apply {
        textSize = MEASURED_AT
        typeface = Typeface.create(strongFamily, if (theme.weight == WeightChoice.BOLD) Typeface.BOLD else Typeface.NORMAL)
    }

    fun strong(color: ColorProvider, size: TextUnit) = TextStyle(color, size, weight, fontFamily = FontFamily(strongFamily))
    fun plain(color: ColorProvider, size: TextUnit) = TextStyle(color, size, fontFamily = FontFamily(family))

    /** The largest size up to [max] at which [text] fits on one line of this space. */
    fun fit(text: String, width: Dp, height: Dp, max: Float): TextUnit {
        val byWidth = width.value / (paint.measureText(text).coerceAtLeast(1f) / MEASURED_AT) * SPARE
        val byHeight = height.value / LINE_HEIGHT
        return (minOf(byWidth, byHeight) / fontScale).coerceIn(14f / fontScale, max).sp
    }

    /** How wide [text] is in [strong] type. */
    fun width(text: String, size: TextUnit): Dp = (paint.measureText(text) / MEASURED_AT * size.value * fontScale / SPARE).dp

    /** Keeps the sign of "+1" in front of it when the rest of the phone reads from right to left. */
    fun oneWay(text: String): String = BidiFormatter.getInstance(locale).unicodeWrap(text)

    /** Text in RemoteViews takes the width it wants, so what may not is cut here. */
    fun shorten(text: String, size: TextUnit, width: Dp): String =
        TextUtils.ellipsize(text, paint, width.value / fontScale / size.value * MEASURED_AT, TextUtils.TruncateAt.END).toString()

    /** The height of a line of text. */
    fun line(size: TextUnit): Dp = (size.value * fontScale * LINE_HEIGHT).dp

    private companion object {
        const val MEASURED_AT = 100f

        /** A launcher may round text a little wider than it measures here. */
        const val SPARE = 0.97f
    }
}

/** Height of a line of text relative to its size, with a little to spare. */
internal const val LINE_HEIGHT = 1.3f
