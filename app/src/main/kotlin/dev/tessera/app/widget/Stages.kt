package dev.tessera.app.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.text.format.DateFormat
import androidx.annotation.ColorRes
import dev.tessera.core.motion.Font
import dev.tessera.core.motion.Stage
import dev.tessera.core.motion.TextRuler
import kotlinx.serialization.json.JsonElement
import java.time.ZonedDateTime
import java.util.Locale

/** What a drawing needs to know about this phone. */
class Stages(private val context: Context) {
    val locale: Locale get() = context.resources.configuration.locales[0]

    val ruler = TextRuler { text, size, weight, font, italic ->
        Paint().apply {
            textSize = size
            typeface = typeface(font, weight, italic)
        }.measureText(text)
    }

    fun stage(
        width: Float,
        height: Float,
        data: Map<String, JsonElement>,
        before: Map<String, Double> = emptyMap(),
        entering: Boolean = false,
        still: Double? = null,
        now: ZonedDateTime = ZonedDateTime.now(),
        corner: Float = this.corner,
        clocksApart: Boolean = false,
    ) = Stage(
        width, height, now, locale, ruler, data,
        corner = corner,
        hours24 = DateFormat.is24HourFormat(context),
        dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES,
        palette = palette(),
        before = before,
        entering = entering,
        still = still,
        clocksApart = clocksApart,
    )

    /** How round Android wants a widget to be, in dp. */
    val corner: Float
        get() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return 24f
            return context.resources.getDimension(android.R.dimen.system_app_widget_background_radius) / context.resources.displayMetrics.density
        }

    /** The colours that Android takes from the wallpaper. Before Android 12 there are none, and a drawing uses its own. */
    private fun palette(): Map<String, Int> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return emptyMap()
        return mapOf(
            "primary" to android.R.color.system_accent1_600, "primarySoft" to android.R.color.system_accent1_100, "primaryDeep" to android.R.color.system_accent1_800,
            "second" to android.R.color.system_accent2_600, "secondSoft" to android.R.color.system_accent2_100, "secondDeep" to android.R.color.system_accent2_800,
            "third" to android.R.color.system_accent3_600, "thirdSoft" to android.R.color.system_accent3_100, "thirdDeep" to android.R.color.system_accent3_800,
            "paper" to android.R.color.system_neutral1_10, "ink" to android.R.color.system_neutral1_900,
        ).mapValues { (_, id) -> color(id) }
    }

    private fun color(@ColorRes id: Int) = context.getColor(id)

    companion object {
        fun typeface(font: Font, weight: Int, italic: Boolean): Typeface {
            val family = when (font) {
                Font.DEFAULT -> Typeface.DEFAULT
                Font.SANS -> Typeface.SANS_SERIF
                Font.SERIF -> Typeface.SERIF
                Font.MONO -> Typeface.MONOSPACE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) return Typeface.create(family, weight, italic)
            return Typeface.create(
                family,
                when {
                    weight >= 600 && italic -> Typeface.BOLD_ITALIC
                    weight >= 600 -> Typeface.BOLD
                    italic -> Typeface.ITALIC
                    else -> Typeface.NORMAL
                },
            )
        }
    }
}
