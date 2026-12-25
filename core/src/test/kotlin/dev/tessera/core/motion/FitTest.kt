package dev.tessera.core.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FitTest {
    private var measured = 0

    /** Every letter is half as wide as the text is high. */
    private val fit = Fit({ text, size, _, _, _ -> measured++; text.length * size / 2 }, 400, Font.SANS, italic = false)

    @Test fun `text that fits stays as it is`() {
        val fitted = fit.into("Hello there", 20f, 110f, 1)
        assertEquals(listOf("Hello there"), fitted.lines)
        assertEquals(20f, fitted.size)
    }

    @Test fun `it wraps before it gets smaller`() {
        val fitted = fit.into("Hello there", 20f, 60f, 2)
        assertEquals(listOf("Hello", "there"), fitted.lines)
        assertEquals(20f, fitted.size)
    }

    @Test fun `it gets a little smaller before something is left out`() {
        val fitted = fit.into("Hello there", 20f, 100f, 1)
        assertEquals(listOf("Hello there"), fitted.lines)
        assertTrue("${fitted.size}", fitted.size < 20f && fitted.size >= 14f)
    }

    @Test fun `what does not fit ends in dots, on the last line that there is`() {
        val fitted = fit.into("one two three four five six seven", 20f, 70f, 2)
        assertEquals("the size is still readable", 14f, fitted.size, 0.01f)
        assertEquals(listOf("one two", "three fou…"), fitted.lines)
        assertTrue(fitted.lines.all { it.length * fitted.size / 2 <= 70f })
        assertEquals("a single long word too", listOf("Donaudampf…"), fit.into("Donaudampfschifffahrt", 20f, 77f, 1).lines)
    }

    @Test fun `a number is never cut, because it would look like another one`() {
        val fitted = fit.into("1,234,500", 20f, 45f, 1)
        assertEquals(listOf("1,234,500"), fitted.lines)
        assertEquals(10f, fitted.size, 0.01f)
        assertEquals(listOf("Leave at…"), fit.into("Leave at 10:35", 20f, 85f, 1).lines)
        assertEquals("a year at the end that fits stays", listOf("Trip to Rome 2027 and…"), fit.into("Trip to Rome 2027 and more", 20f, 157f, 1).lines)
        assertEquals("no width, no size", 14f, fit.into("1500", 20f, 0f, 1).size, 0.01f)
    }

    @Test fun `line breaks are kept, and what they push out is not lost without a sign`() {
        assertEquals(listOf("a", "b"), fit.into("a\nb", 20f, 100f, 3).lines)
        assertEquals(listOf("a", "b c d"), fit.into("a\nb\nc\nd", 20f, 100f, 2).lines)
        assertEquals(listOf("ab cd e…"), fit.into("ab\ncd\nef\ngh", 20f, 56f, 1).lines)
    }

    @Test fun `an emoji is never cut in half`() {
        val fitted = fit.into("🌧️🌧️🌧️🌧️🌧️🌧️🌧️🌧️", 20f, 56f, 1)
        assertTrue(fitted.lines.single(), fitted.lines.single().dropLast(1).let { it.isNotEmpty() && !it.last().isHighSurrogate() })
        assertEquals("🌧", "🌧🌧".cut(3))
        assertEquals("🌧🌧", "🌧🌧".cut(9))
    }

    @Test fun `long texts are measured only a few times, and a width of nothing is no problem`() {
        fit.into("x".repeat(1000), 20f, 100f, 1)
        assertTrue("$measured", measured < 60)
        assertEquals(listOf("H…"), fit.into("Hello", 20f, 0f, 1).lines)
        assertEquals(1, fit.into("Hello", 20f, Float.NaN, 1).lines.size)
    }
}
