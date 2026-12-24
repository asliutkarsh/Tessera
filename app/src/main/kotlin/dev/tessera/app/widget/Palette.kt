package dev.tessera.app.widget

import android.content.Context
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.glance.unit.ColorProvider
import dev.tessera.core.Theme
import dev.tessera.core.ThemeMode
import androidx.glance.color.ColorProvider as DayNightColorProvider

/** The colours of one widget. */
class Palette(
    val background: ColorProvider,
    val track: ColorProvider,
    val text: ColorProvider,
    val muted: ColorProvider,
    val accent: ColorProvider,
    val up: ColorProvider,
    val down: ColorProvider,
    val warning: ColorProvider,
) {
    private class Shade(
        val background: Color, val track: Color, val text: Color, val muted: Color,
        val accent: Color, val up: Color, val down: Color, val warning: Color,
    )

    companion object {
        val FALLBACK_ACCENT = Color(0xFFA5B4FC)

        fun of(context: Context, theme: Theme): Palette {
            val chosen = if (theme.accent == Theme.DYNAMIC_ACCENT) null else Color(android.graphics.Color.parseColor(theme.accent))
            val dark = shade(Color(0xFF16171A), Color(0xFF2E3036), chosen ?: dynamicAccent(context, dark = true))
            return when (theme.mode) {
                ThemeMode.DARK -> single(dark)
                ThemeMode.OLED -> single(shade(Color.Black, Color(0xFF26272B), chosen ?: dynamicAccent(context, dark = true)))
                ThemeMode.LIGHT -> single(light(context, chosen))
                ThemeMode.SYSTEM -> pair(light(context, chosen), dark)
            }
        }

        fun dynamicAccent(context: Context, dark: Boolean): Color = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                Color(context.getColor(if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600))
            dark -> FALLBACK_ACCENT
            else -> Color(0xFF4F46E5)
        }

        private fun shade(background: Color, track: Color, accent: Color) = Shade(
            background, track, text = Color(0xFFF4F4F5), muted = Color(0xFF9A9BA3), accent,
            up = Color(0xFF4ADE80), down = Color(0xFFF87171), warning = Color(0xFFFBBF24),
        )

        private fun light(context: Context, accent: Color?) = Shade(
            background = Color(0xFFFFFFFF), track = Color(0xFFE4E4E7), text = Color(0xFF18181B), muted = Color(0xFF63646C),
            accent = accent ?: dynamicAccent(context, dark = false),
            up = Color(0xFF15803D), down = Color(0xFFB91C1C), warning = Color(0xFFB45309),
        )

        private fun single(shade: Shade) = pair(shade, shade)

        private fun pair(day: Shade, night: Shade): Palette {
            fun color(pick: (Shade) -> Color): ColorProvider {
                val (a, b) = pick(day) to pick(night)
                return if (a == b) ColorProvider(a) else DayNightColorProvider(day = a, night = b)
            }
            return Palette(
                color(Shade::background), color(Shade::track), color(Shade::text), color(Shade::muted),
                color(Shade::accent), color(Shade::up), color(Shade::down), color(Shade::warning),
            )
        }
    }
}
