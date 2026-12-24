package dev.tessera.app.widget

import android.content.Context
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.glance.unit.ColorProvider
import dev.tessera.core.RenderedColors
import dev.tessera.core.Theme
import dev.tessera.core.ThemeMode
import dev.tessera.core.WidgetColor
import dev.tessera.core.WidgetColor.Named
import androidx.glance.color.ColorProvider as DayNightColorProvider

/** The colours of one card. Whatever a template asks for, text on it stays readable. */
class Palette private constructor(private val day: Shade, private val night: Shade) {
    val background = color { it.background }
    /** The main text, in the card's own colour if it has one. */
    val value = color { it.value }
    val text = color { it.text }
    val muted = color { it.muted }
    val accent = color { it.accent }
    val track = color { it.track }
    val button = color { it.button }
    val up = color { it.up }
    val down = color { it.down }
    val warning = color { it.warning }

    /** A colour chosen for one piece of text, such as the end of a row. */
    fun of(chosen: WidgetColor): ColorProvider = color { it.readable(chosen) }

    private fun color(pick: (Shade) -> Color): ColorProvider {
        val (a, b) = pick(day) to pick(night)
        return if (a == b) ColorProvider(a) else DayNightColorProvider(day = a, night = b)
    }

    companion object {
        private val FALLBACK_ACCENT = Color(0xFFA5B4FC)

        fun of(context: Context, theme: Theme, colors: RenderedColors): Palette {
            val chosen = if (theme.accent == Theme.DYNAMIC_ACCENT) null else Color(android.graphics.Color.parseColor(theme.accent))
            fun shade(tone: Tone) = Shade(tone, colors, chosen ?: dynamicAccent(context, dark = tone != Tone.LIGHT))
            return when (theme.mode) {
                ThemeMode.DARK -> shade(Tone.DARK).let { Palette(it, it) }
                ThemeMode.OLED -> shade(Tone.OLED).let { Palette(it, it) }
                ThemeMode.LIGHT -> shade(Tone.LIGHT).let { Palette(it, it) }
                ThemeMode.SYSTEM -> Palette(day = shade(Tone.LIGHT), night = shade(Tone.DARK))
            }
        }

        /** Over a photo everything is light, because the scrim under it is always dark. */
        fun onPhoto(colors: RenderedColors): Palette =
            Shade(Tone.PHOTO, colors.copy(background = null), accent = Color.White).let { Palette(it, it) }

        fun dynamicAccent(context: Context, dark: Boolean): Color = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                Color(context.getColor(if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600))
            dark -> FALLBACK_ACCENT
            else -> Color(0xFF4F46E5)
        }
    }
}

/** The colours of a theme before a card changes any of them. All are opaque, because icons and shapes are white until they are tinted. */
private enum class Tone(val background: Color, val track: Color, val button: Color, val text: Color, val muted: Color, val warning: Color) {
    DARK(Color(0xFF16171A), Color(0xFF2E3036), Color(0xFF26272C), Color(0xFFF4F4F5), Color(0xFF9A9BA3), Color(0xFFFBBF24)),
    OLED(Color.Black, Color(0xFF26272B), Color(0xFF1B1C1F), Color(0xFFF4F4F5), Color(0xFF9A9BA3), Color(0xFFFBBF24)),
    LIGHT(Color.White, Color(0xFFE4E4E7), Color(0xFFF1F1F4), Color(0xFF18181B), Color(0xFF63646C), Color(0xFFB45309)),
    PHOTO(Color(0xFF1C1C1E), Color(0xFF85858C), Color(0xFF3A3A3D), Color.White, Color(0xFFD4D4D8), Color(0xFFFBBF24)),
}

/** A named colour as text on dark and on light, and as a background in each theme. */
private class Tint(onDark: Long, onLight: Long, dark: Long, oled: Long, light: Long) {
    val onDark = Color(onDark)
    val onLight = Color(onLight)
    private val dark = Color(dark)
    private val oled = Color(oled)
    private val light = Color(light)

    fun background(tone: Tone): Color = when (tone) {
        Tone.DARK, Tone.PHOTO -> dark
        Tone.OLED -> oled
        Tone.LIGHT -> light
    }
}

private val Named.tint: Tint
    get() = when (this) {
        Named.RED -> Tint(0xFFF87171, 0xFFB91C1C, dark = 0xFF741D21, oled = 0xFF581216, light = 0xFFFFE0DE)
        Named.ORANGE -> Tint(0xFFFB923C, 0xFFC2410C, dark = 0xFF82380B, oled = 0xFF632906, light = 0xFFFFE6D1)
        Named.YELLOW -> Tint(0xFFFACC15, 0xFF946200, dark = 0xFF735300, oled = 0xFF543C00, light = 0xFFFFF1B8)
        Named.GREEN -> Tint(0xFF4ADE80, 0xFF15803D, dark = 0xFF14492C, oled = 0xFF0C3720, light = 0xFFD9F5E2)
        Named.BLUE -> Tint(0xFF60A5FA, 0xFF1D4ED8, dark = 0xFF173A78, oled = 0xFF0F2A5E, light = 0xFFDDEAFF)
        Named.PURPLE -> Tint(0xFFB794F6, 0xFF7C3AED, dark = 0xFF45267C, oled = 0xFF331A60, light = 0xFFECE4FF)
        Named.GRAY -> Tint(0xFFA1A1AA, 0xFF52525B, dark = 0xFF33353B, oled = 0xFF232428, light = 0xFFEDEDF0)
    }

/** The colours of one card in one theme. */
private class Shade(theme: Tone, colors: RenderedColors, accent: Color) {
    val background: Color = when (val chosen = colors.background) {
        null -> theme.background
        is Named -> chosen.tint.background(theme)
        is WidgetColor.Rgb -> chosen.color
    }
    private val isLight = background.luminance() > EVEN_LUMINANCE
    private val isOwn = colors.background != null

    /** On a strong background the theme's accent and the green and red of a trend would clash, so all is one ink. */
    private val isOneInk = isOwn && listOf(background.red, background.green, background.blue).let { it.max() - it.min() > 0.1f }

    /** The theme that suits the background, which is not the widget's own when a dark widget has a light card. */
    private val tone = if (!isOwn) theme else if (isLight) Tone.LIGHT else Tone.DARK

    val text = tone.text.readable()
    val value = colors.value?.let(::readable) ?: text
    val muted = if (isOwn) text.copy(alpha = 0.72f).compositeOver(background).readable() else tone.muted
    val accent = colors.accent?.let(::readable) ?: if (isOneInk) text else accent.readable(MARK_CONTRAST)
    val track = if (isOwn) text.copy(alpha = if (isLight) 0.16f else 0.22f).compositeOver(background) else tone.track
    val button = when {
        !isOwn -> tone.button
        contrast(text, background) >= 6 -> text.copy(alpha = if (isLight) 0.08f else 0.12f).compositeOver(background)
        // On a background of medium brightness a button moves away from its label rather than towards it.
        else -> (if (isLight) Color.White else Color.Black).copy(alpha = 0.18f).compositeOver(background)
    }
    val up = if (isOneInk) text else readable(Named.GREEN)
    val down = if (isOneInk) text else readable(Named.RED)
    val warning = tone.warning.readable(MARK_CONTRAST)

    fun readable(chosen: WidgetColor): Color = when (chosen) {
        is Named -> if (isLight) chosen.tint.onLight else chosen.tint.onDark
        is WidgetColor.Rgb -> chosen.color
    }.readable()

    /** Leaves a colour alone when it stands out enough, and otherwise moves it only as far towards black or white as needed. */
    private fun Color.readable(contrast: Float = TEXT_CONTRAST): Color {
        val end = if (isLight) Color.Black else Color.White
        return (0..STEPS).map { lerp(this, end, it / STEPS.toFloat()) }.firstOrNull { contrast(it, background) >= contrast } ?: end
    }

    private companion object {
        /** Black and white stand out equally from a background this bright, by 4.58 to 1. */
        const val EVEN_LUMINANCE = 0.179f
        const val TEXT_CONTRAST = 4.5f
        const val MARK_CONTRAST = 3f
        const val STEPS = 20
    }
}

private val WidgetColor.Rgb.color: Color get() = Color(0xFF000000 or rgb.toLong())

/** As WCAG defines it, from 1 to 21. */
private fun contrast(a: Color, b: Color): Float {
    val (x, y) = a.luminance() to b.luminance()
    return (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f)
}
