package dev.tessera.app

import android.app.Application
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.glance.unit.ColorProvider
import dev.tessera.app.widget.Palette
import dev.tessera.core.RenderedColors
import dev.tessera.core.Theme
import dev.tessera.core.ThemeMode
import dev.tessera.core.WidgetColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WidgetColorsTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val levels = 0..255 step 51
    private val anyColor = levels.flatMap { r -> levels.flatMap { g -> levels.map { b -> WidgetColor.Rgb((r shl 16) or (g shl 8) or b) } } }

    private fun ColorProvider.rgb() = getColor(app)

    /** As WCAG defines it. */
    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    private fun assertReadable(palette: Palette, where: String) {
        val background = palette.background.rgb()
        fun check(name: String, color: ColorProvider, atLeast: Float, on: Color = background) {
            val actual = contrast(color.rgb().compositeOver(on), on)
            assertTrue("$name is $actual to 1 $where", actual >= atLeast)
        }
        check("The value", palette.value, 4.5f)
        check("Quiet text", palette.muted, 4.5f)
        check("A rise", palette.up, 4.5f)
        check("A fall", palette.down, 4.5f)
        check("A button", palette.text, 4.5f, on = palette.button.rgb())
        check("The accent", palette.accent, 3f)
        check("The error dot", palette.warning, 3f)
        WidgetColor.Named.entries.forEach { check("A row in $it", palette.of(it), 4.5f) }
    }

    @Test fun `everything can be read on any background`() {
        val clashing = RenderedColors(value = WidgetColor.Rgb(0xF5C451), accent = WidgetColor.Named.RED)
        ThemeMode.entries.forEach { mode ->
            val theme = Theme(mode, accent = "#F5C451")
            (anyColor + WidgetColor.Named.entries + null).forEach { background ->
                assertReadable(Palette.of(app, theme, RenderedColors(background = background)), "on $background in $mode")
                assertReadable(Palette.of(app, theme, clashing.copy(background = background)), "on $background in $mode with its own colours")
            }
        }
    }

    @Test fun `a colour that can be read is used exactly as written`() {
        val pink = WidgetColor.Rgb(0xFF8FAB)
        val palette = Palette.of(app, Theme(ThemeMode.DARK, accent = "#7CFFB2"), RenderedColors(value = pink))
        assertEquals(Color(0xFFFF8FAB), palette.value.rgb())
        assertEquals(Color(0xFF7CFFB2), palette.accent.rgb())
        assertEquals("The rest of the card stays as it was", Color(0xFFF4F4F5), palette.text.rgb())
    }
}
