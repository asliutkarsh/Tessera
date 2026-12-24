package dev.tessera.core.motion

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnfinishedTest {
    /** Every shape, also those in groups. */
    private fun shapes(json: JsonElement?): Int = ((json as? JsonObject)?.get("draw") as? JsonArray).orEmpty().sumOf { 1 + shapes(it) }

    @Test fun `wherever an answer stops, what there is can be drawn, and it only ever grows`() {
        for (name in listOf("cat", "scoreboard", "water")) {
            val whole = Drawings.fixture(name)
            var last: String? = null
            var most = 0
            for (length in 0..whole.length) {
                val draft = Unfinished.close(whole.take(length))
                if (draft == last) continue
                assertNotNull("$name at $length was there before", draft)
                last = draft
                val count = shapes(Json.parseToJsonElement(draft!!))
                assertTrue("$name at $length has $count shapes instead of $most", count >= most)
                most = count
                val motion = Drawings.parse(draft)
                Document(MotionPainter(motion, Drawings.stage(motion)).paint().bytes)
            }
            assertEquals(Json.parseToJsonElement(whole), Json.parseToJsonElement(last!!))
        }
    }

    @Test fun `there is nothing to see until the first shape is complete`() {
        val start = """{ "size": [100, 100], "background": { "linear": [0, 0, 0, 100], "colors": ["#112233", "#445566"] }, "draw": [ """
        assertNull(Unfinished.close(""))
        assertNull(Unfinished.close("Let me think about {this}."))
        assertNull(Unfinished.close(start))
        assertNull(Unfinished.close("""$start{ "type": "rect", "fill": { "radial": [1, 2, 3], "colors": ["#112233"] }"""))
        val shape = """{ "type": "circle", "r": 5, "fill": "#FFFFFF" }"""
        assertEquals("$start$shape]}", Unfinished.close("$start$shape"))
        assertEquals("$start$shape]}", Unfinished.close("""$start$shape, { "type": "rec"""))
    }

    @Test fun `a group is shown while it is still being filled`() {
        val shape = """{"type":"circle","r":5,"fill":"#FFFFFF"}"""
        assertEquals(
            """{"draw":[$shape,{"type":"group","draw":[$shape]}]}""",
            Unfinished.close("""{"draw":[$shape,{"type":"group","draw":[$shape,{"type":"path","d":"M0 0 L"""),
        )
    }

    @Test fun `words and code fences around the JSON do not matter`() {
        val json = """{ "draw": [{ "type": "rect" }] }"""
        assertEquals(json, Unfinished.close("Here is your {lovely} widget:\n```json\n$json\n```\nTap it { \"twice\" }."))
        assertEquals("""{ "draw": [{ "type": "rect" }]}""", Unfinished.close("```\n{ \"draw\": [{ \"type\": \"rect\" }, {"))
    }

    @Test fun `brackets and quotes inside texts are not structure`() {
        val text = """{"draw":[{"type":"text","text":"{cups.value} of [8] \"}]}\" \\"}"""
        assertEquals("$text]}", Unfinished.close("$text,{\"type\":\"text\",\"text\":\"}]"))
        assertEquals("still inside of a text", null, Unfinished.close("""{"draw":[{"type":"text","text":"a \"}]}"""))
        assertEquals(null, Unfinished.close("""{"draw":[{"type":"text","text":"a \"""".dropLast(1)))
    }

    @Test fun `brackets that do not match are not repaired`() {
        assertNull(Unfinished.close("""{"draw":[{"type":"rect"]]"""))
        assertNull(Unfinished.close("""{"draw":[}"""))
        assertNull(Unfinished.close("""{"a"]"""))
    }
}
