package dev.tessera.core

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonPathTest {
    private val root = Json.parseToJsonElement(
        """{"data":{"price":12.5,"pax-gold":{"inr":1},"a b":2,"x]y":3,"none":null},"list":[{"id":1},{"id":2},{"id":3}]}""",
    )

    private fun select(path: String) = JsonPath.parse(path).select(root).map { it.toDisplayText() }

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

    @Test fun rejectsWhatItCannotDo() {
        listOf("..price", ".list[?(@.id==1)]", ".list[", ".list[abc]", ".", "data", ".list[1:x]").forEach {
            assertThrows(it, BindingSyntaxException::class.java) { JsonPath.parse(it) }
        }
    }
}
