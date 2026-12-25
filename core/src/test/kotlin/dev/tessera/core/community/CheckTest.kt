package dev.tessera.core.community

import dev.tessera.core.share.SharedWidget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CheckTest {
    private val dot = """{ "type": "circle", "cx": 50, "cy": 50, "r": 20, "fill": "#fff" }"""

    private fun report(data: String = "", draw: String = dot, more: String = "") = Check.report("""{ "name": "Dot", "size": [170, 170], $more "data": { $data }, "draw": [$draw] }""")

    private fun text(formula: String) = """{ "type": "text", "x": 10, "y": 50, "size": 20, "fill": "#fff", "text": "{$formula}" }"""

    @Test fun `the widgets of the app may be published`() {
        // Those that are a stack only name the others.
        val drawings = File("../app/src/main/assets/motions").listFiles()!!.filter { "\"stack\"" !in it.readText() }
        assertTrue(drawings.size > 50)
        assertEquals(emptyList<String>(), drawings.flatMap { drawing -> Check.report(drawing.readText()).mistakes.map { "${drawing.name}: $it" } })
        assertEquals("Dot", report().name)
    }

    @Test fun `mistakes are found in every card, at every hour and in every weather`() {
        assertEquals(listOf("It asks for w.now.nothing, which does not exist"), report(""""w": { "type": "weather", "place": "Pune" }""", text("w.now.nothing")).mistakes)
        assertTrue(report(draw = text("hour > 20 ? broken(1) : 1")).mistakes.isNotEmpty())
        assertTrue(report(""""w": { "type": "weather", "place": "Pune" }""", """{ "type": "circle", "cx": 5, "cy": 5, "r": 5, "fill": "{w.now.sky == 'fog' ? 'foggy' : '#fff'}" }""").mistakes.isNotEmpty())
        val card = { draw: String -> """{ "size": [170, 170], "draw": [$draw] }""" }
        assertEquals(emptyList<String>(), Check.report("""{ "stack": [${card(dot)}, ${card(dot)}] }""").mistakes)
        assertTrue(Check.report("""{ "stack": [${card(dot)}, ${card("""{ "type": "blob" }""")}] }""").mistakes.isNotEmpty())
        assertTrue(Check.report("[]").mistakes.isNotEmpty())
    }

    @Test fun `keys and headers are not published`() {
        fun mistakes(source: String) = report(""""r": { "type": "rest", "sample": { "a": "https://a.example/?token=1" }, $source }""", text("r.a")).mistakes
        assertEquals(emptyList<String>(), mistakes(""""url": "https://a.example/v1?q=1&keyboard=3""""))
        assertEquals(1, mistakes(""""url": "https://a.example/v1", "headers": { "X-Key": "1" }""").size)
        listOf("https://a.example/?appid=1", "https://a.example/?q=1&apiKey=2", "https://a.example/?access_token=1", "https://me:pw@a.example/", "https://a.example/#sig=1").forEach {
            assertEquals(it, listOf("The address at a.example seems to carry a key or a name"), mistakes(""""url": "$it""""))
            assertTrue(it, "The address at a.example seems to carry a key or a name" in report(more = """"taps": [{ "area": [0, 0, 9, 9], "do": "$it" }],""").mistakes)
        }
    }

    @Test fun `a tap may not tell a page what is on the phone`() {
        fun mistakes(url: String) = report(""""steps": { "type": "steps" }""", text("steps.value"), """"taps": [{ "do": "$url" }],""").mistakes
        assertEquals(emptyList<String>(), mistakes("https://a.example/"))
        assertEquals(listOf("A tap would pass on something from the phone to a web page"), mistakes("https://a.example/{steps.value}"))
    }

    @Test fun `what cannot be seen from the examples is said`() {
        val report = report(""""r": { "type": "rest", "url": "https://a.example/" }""", text("r.price"))
        assertEquals(emptyList<String>(), report.mistakes)
        assertEquals(1, report.notes.size)
    }

    @Test fun `what comes with the app can be shared`() {
        val texts = File("../app/src/main/assets/motions").listFiles()!!.sorted().associateWith(File::readText).filterValues { "\"stack\"" !in it }
        val refused = texts.filterValues { SharedWidget.open(it) !is SharedWidget }.keys
        assertEquals(emptyList<String>(), refused.map { it.name })
    }
}
