package dev.tessera.core.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorsTest {
    private fun parse(text: String, palette: Map<String, Int> = emptyMap()) = "%08X".format(Colors.parse(text, palette))

    @Test fun `colours are read as in CSS, with the opacity last`() {
        assertEquals("FF12ABEF", parse("#12abEF"))
        assertEquals("8012ABEF", parse("#12ABEF80"))
        assertEquals("FF11AAFF", parse(" #1af "))
        assertEquals("8811AAFF", parse("#1AF8"))
        assertEquals("FF0A141E", parse("rgb(10, 20, 30)"))
        assertEquals("7F0A141E", parse("rgba(10,20,30,0.5)"))
        assertEquals("7F0A141E", parse("rgb(10 20 30 / 50%)"))
        assertEquals("FFFF00FF", parse("rgba(300, 0, 255, 7)"))
        assertEquals("FFFFFFFF", parse("White"))
        assertEquals("00000000", parse("transparent"))
    }

    @Test fun `wallpaper colours come from the phone, or are made up when it has none`() {
        val palette = mapOf("primary" to 0xFF102030.toInt())
        assertEquals("FF102030", parse("@primary", palette))
        assertEquals("66102030", parse("@primary/40", palette))
        assertEquals("00102030", parse("@primary/0", palette))
        assertEquals("FF5B5BD6", parse("@primary"))
        assertEquals("FF1B1A22", parse("@ink", palette))
    }

    @Test fun `what is no colour is a mistake that says how to write one`() {
        val wrong = listOf(
            "", "#", "#12", "#12345", "#1234567", "#GG0000", "#-12345", "#+12345", "bleu", "@accent", "@primary/half", "hsl(1, 2%, 3%)",
            "rgb(1.2.3, 4, 5)", "rgba(1, 2, 3, .)", "rgb(1, 2)", "rgba(1" + " ".repeat(100_000) + "x",
        )
        for (text in wrong) try {
            parse(text)
            throw AssertionError("$text should have failed")
        } catch (e: FormulaException) {
            assertTrue(e.message, "is not a colour" in e.message!! && e.message!!.length < 250)
        }
    }

    @Test fun `colours fade and mix`() {
        assertEquals("80102030", "%08X".format(Colors.fade(0xFF102030.toInt(), 0.503f)))
        assertEquals("what is half there already fades from there", "40102030", "%08X".format(Colors.fade(0x80102030.toInt(), 0.5f)))
        val black = 0xFF000000.toInt()
        assertEquals("FF7F7F7F", "%08X".format(Colors.mix(black, -1, 0.5)))
        assertEquals(black, Colors.mix(black, -1, -3.0))
        assertEquals(-1, Colors.mix(black, -1, 3.0))
    }
}
