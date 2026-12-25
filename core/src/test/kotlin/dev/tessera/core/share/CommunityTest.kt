package dev.tessera.core.share

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommunityTest {
    private fun entry(id: String = "sleepy-fox-12", name: String = "Sleepy fox", more: String = "") =
        """{ "id": "$id", "name": "$name", "by": "octocat", "width": 360, "height": 170, "words": ["night"], "added": "2026-12-26" $more }"""

    @Test fun `a list is read, and searched by the beginning of words`() {
        val fox = Community.read("""{ "widgets": [ ${entry()} ], "more": 1 }""")!!.single()
        assertEquals(listOf("sleepy-fox-12", "Sleepy fox", "octocat", "360.0", "170.0"), listOf(fox.id, fox.name, fox.by, "${fox.width}", "${fox.height}"))
        listOf("", "fox", "NIG sle", "octo").forEach { assertTrue(it, fox.matches(it)) }
        assertFalse(fox.matches("fox day"))
        assertEquals(emptyList<CommunityWidget>(), Community.read("""{ "widgets": [] }"""))
    }

    @Test fun `entries with mistakes are left out`() {
        val wrong = listOf(
            entry(id = "../../secrets"), entry(id = "UPPER"), entry(id = "a".repeat(61)), entry(id = ""), entry(name = " "), entry(more = """, "width": 1e9"""), entry(more = """, "height": "tall""""),
            entry(more = """, "id": ["a"]"""), "7", "null", "[]", "{}",
        )
        assertEquals(listOf("good"), Community.read("""{ "widgets": [ ${(wrong + entry(id = "good") + entry(id = "good", name = "Twice")).joinToString()} ] }""")!!.map { it.id })
        val odd = Community.read("""{ "widgets": [ ${entry(name = "Fox\\u202Ecod\\u0000 \uD83D\uDC68\\u200D\uD83D\uDE80${"x".repeat(100)}", more = """, "by": "<b>me</b>", "words": { "a": 1 }""")} ] }""")!!.single()
        assertEquals("Foxcod \uD83D\uDC68\u200D\uD83D\uDE80".padEnd(60, 'x'), odd.name)
        assertNull(odd.by)
        listOf("", "nothing", "<html>", "[]", """{ "widgets": 3 }""", "[".repeat(100_000)).forEach { assertNull(it.take(20), Community.read(it)) }
    }

    @Test fun `the forms are filled in`() {
        val link = ShareLink.address(ShareLink.pack("""{ "name": "A & B" }"""))
        val form = Community.publish("Tea & 100% cake +1 é", link)
        assertTrue(form.hasLink)
        assertEquals("widget.yml" to "Widget: Tea & 100% cake +1 é", form.address.toHttpUrl().run { queryParameter("template") to queryParameter("title") })
        assertEquals(link, form.address.toHttpUrl().queryParameter("link"))
        assertFalse("GitHub reads it, but other programs do not", '+' in form.address)
        val long = Community.publish("Tea", ShareLink.address("A".repeat(7_500)))
        assertFalse(long.hasLink)
        assertNull(long.address.toHttpUrl().queryParameter("link"))
        assertEquals("sleepy-fox-12", Community.report("sleepy-fox-12").toHttpUrl().queryParameter("widget"))
    }
}
