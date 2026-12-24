package dev.tessera.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GalleryIndexTest {
    private fun widget(name: String) = """{ "name": "$name", "layout": { "type": "text", "text": "x" } }"""
    private fun gallery(vararg entries: String) = """{ "schema": 1, "widgets": [${entries.joinToString()}] }"""

    @Test fun `entries that cannot be read are left out`() {
        val entries = GalleryIndex.parse(
            gallery(
                """{ "author": "Ada", "template": ${widget("One")} }""",
                """{ "author": "Eve", "template": { "name": "From the future", "layout": { "type": "hologram" } } }""",
                """{ "template": "text" }""", "3", "null", "{}",
                """{ "template": ${widget("Two")}, "extra": true }""",
            ),
        )!!
        assertEquals(listOf("One" to "Ada", "Two" to null), entries.map { it.template.name to it.author })
        entries.forEach { assertEquals(it.template, (TemplateParser.parse(it.json) as ParseResult.Valid).template) }
    }

    @Test fun `authors are short and plain`() {
        fun author(json: String) = GalleryIndex.parse(gallery("""{ "author": $json, "template": ${widget("T")} }"""))!!.single().author
        assertEquals("Ada L", author("\"  Ada\\n\\n L \""))
        assertEquals("gpj.exe", author("\"\\u202Egpj.exe\""))
        assertEquals(40, author("\"${"x".repeat(500)}\"")!!.length)
        listOf("\"  \"", "null", "{}", "[\"a\"]").forEach { assertNull(it, author(it)) }
    }

    @Test fun `other documents are not a gallery`() {
        listOf("", "x", "[]", "{}", """{ "widgets": {} }""", """{ "schema": 2, "widgets": [] }""", "<html>", " ".repeat(5_000_000), "[".repeat(200_000))
            .forEach { assertNull(it.take(30), GalleryIndex.parse(it)) }
        assertEquals(emptyList<GalleryEntry>(), GalleryIndex.parse("""{ "widgets": [] }"""))
        assertEquals(300, GalleryIndex.parse(gallery(*Array(400) { """{ "template": ${widget("$it")} }""" }))!!.size)
    }
}
