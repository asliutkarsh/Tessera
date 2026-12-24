package dev.tessera.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonPathTest {
    private val root = Json.parseToJsonElement(
        """{"data":{"price":12.5,"pax-gold":{"inr":1},"a b":2,"x]y":3,"none":null},"list":[{"id":1},{"id":2},{"id":3}]}""",
    )

    private fun select(path: String) = JsonPath.parse(path).select(root).filterNot { it is JsonNull }.map { it.toDisplayText() }

    @Test fun names() {
        assertEquals(listOf("12.5"), select(".data.price"))
        assertEquals(listOf("1"), select(".data.pax-gold.inr"))
        assertEquals(listOf("2"), select(".data['a b']"))
        assertEquals(listOf("3"), select(""".data["x]y"]"""))
    }

    @Test fun indexesAndSlices() {
        assertEquals(listOf("1"), select(".list[0].id"))
        assertEquals(listOf("3"), select(".list[-1].id"))
        assertEquals(listOf("1", "2", "3"), select(".list[*].id"))
        assertEquals(listOf("1", "2"), select(".list[:2].id"))
        assertEquals(listOf("2", "3"), select(".list[-2:].id"))
        assertEquals(listOf("1"), select(".list[-99:1].id"))
    }

    @Test fun absentIsEmpty() {
        listOf(".nope", ".data.nope.deeper", ".list[9]", ".list[-9]", ".data[0]", ".list.id", ".data.none", ".list[2:1]").forEach {
            assertTrue(it, select(it).isEmpty())
        }
    }

    @Test fun `stops at the first thing that is not part of the path`() {
        listOf(" - 1", "*2", "?1:2", ")", " | sum", "/4", " .data").forEach { rest ->
            assertEquals(rest, 7, JsonPath.read("\$.a-[0]$rest", 1).end)
        }
        assertEquals(8, JsonPath.read("\$.list.* * 2", 1).end)
    }

    @Test fun `keeps the place of a missing value among the others`() {
        assertEquals(listOf("null", "null", "3"), JsonPath.parse(".list[*][2]").select(Json.parseToJsonElement("""{"list":[[],[1],[1,2,3]]}""")).map { it.toDisplayText() })
    }

    @Test fun rejectsWhatItCannotDo() {
        listOf("..price", ".list[?(@.id==1)]", ".list[", ".list[abc]", ".", "data", ".list[1:x]").forEach {
            assertThrows(it, BindingSyntaxException::class.java) { JsonPath.parse(it) }
        }
    }
}
