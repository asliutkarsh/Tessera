package dev.tessera.core.ai

import dev.tessera.core.FetchResult
import dev.tessera.core.NetworkSource
import dev.tessera.core.WeatherSource
import dev.tessera.core.ai.Part.BATTERY
import dev.tessera.core.ai.Part.CALENDAR
import dev.tessera.core.ai.Part.CLOCK
import dev.tessera.core.ai.Part.DATE
import dev.tessera.core.ai.Part.WEATHER
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

class SetWriterTest {
    private val internet = FakeInternet()
    private var sent: (NetworkSource) -> FetchResult = { FetchResult.Success("{}".encodeToByteArray()) }
    private val ai = AiClient(internet.client)
    private val writer = SetWriter(ai, MotionWriter(ai, { sent(it) }, { text, size, _, _, _ -> text.length * size * 0.55f }, { Locale.UK }))
    private val connection = AiConnection(AiProvider.AZURE, "sk-very-secret", "some-model", "acme.openai.azure.com")

    private val sheet = """{"name":"Harbour","let":{"paper":"dark ? '#16232E' : '#F6E9D7'","ink":"dark ? '#F6E9D7' : '#1E3442'"},""" +
        """"background":{"linear":["left","top","left","bottom"],"colors":["{paper}","#EED7BC"]},"motif":[{"type":"circle","r":9,"fill":"{ink}"}],"type":"Sans"}"""
    private val set = WidgetSet("Paper boats at dusk", place = "Pune, India", style = sheet, edition = 1)

    @After fun stop() = internet.close()

    private fun chat(text: String) = """data: {"choices":[{"delta":{"content":${JsonPrimitive(text)}},"finish_reason":"stop"}]}""" + "\n\n"
    private fun answer(text: String) = internet.answer(chat(text))
    private fun task() = internet.request().json.at("messages").items.last().at("content").string!!
    private fun section(text: String, name: String) = text.substringAfter("<$name>\n").substringBefore("\n</$name>")

    private fun drawing(name: String, data: String? = null) =
        """{"name":"$name","size":[170,170],${data?.let { """"data":{"x":{"type":"$it"${if (it == "weather") ""","place":"Pune"""" else ""}}},""" }.orEmpty()}"draw":[{"type":"group","draw":[{"type":"circle","r":5,"fill":"#FFFFFF"}]}]}"""

    @Test fun `the style sheet is made for all of the widgets`() = runBlocking {
        answer("Here it is:\n```json\n$sheet\n```")
        assertEquals(Written.Ready(sheet), writer.style(connection, set.copy(style = null, edition = 0)))
        val task = task()
        assertEquals("Paper boats at dusk", section(task, "request"))
        assertTrue(task, "4 widgets" in task && "clock (360 x 170), weather (170 x 170), battery (170 x 170), calendar (360 x 170)" in task)
        assertTrue(task, "Do not draw them yet" in task && "<style_sheet>" !in task)
        assertEquals("Harbour", set.name)
    }

    @Test fun `a mistake in the style sheet is corrected before every widget repeats it`() = runBlocking {
        val wrong = sheet.replace("#F6E9D7' : '#1E3442", "#F6E9D7' : 'navy blue").replace("\"r\":9", "\"radius\":9")
        answer(wrong)
        answer(sheet)
        assertEquals(Written.Ready(sheet), writer.style(connection, set.copy(style = null)))
        task()
        val repair = task()
        assertEquals(wrong, section(repair, "previous_answer"))
        val problems = section(repair, "problems")
        assertTrue(problems, "let.ink: \"navy blue\" is not a colour" in problems)
        assertTrue(problems, "motif[0]" in problems && "draw[" !in problems)

        repeat(2) { answer("I like boats.") }
        assertTrue((writer.style(connection, set) as Written.Failed).message.startsWith("The model could not think of a style"))
        internet.answer("""{"error":{"message":"No such key","code":"invalid_api_key"}}""", 401)
        assertTrue("did not accept the key" in (writer.style(connection, set) as Written.Failed).message)
    }

    @Test fun `what was said later changes the sheet that is there`() = runBlocking {
        answer(sheet)
        writer.style(connection, set.copy(changes = listOf("Warmer colours", "Fewer boats")))
        val task = task()
        assertEquals(sheet, section(task, "style_sheet"))
        assertTrue(section(task, "request").endsWith("- Warmer colours\n- Fewer boats"))
        assertTrue(task, "does what was said last" in task)
    }

    @Test fun `a widget follows the sheet and the first one, and is corrected like any other`() = runBlocking {
        val first = drawing("Harbour clock")
        answer(drawing("Harbour weather", "weather").replace("#FFFFFF", "blueish"))
        answer(drawing("Harbour weather", "weather"))
        val steps = mutableListOf<MotionWriter.Step>()
        assertEquals(Written.Ready(drawing("Harbour weather", "weather")), writer.draw(connection, set, Member(WEATHER), first, null, { steps += it }))
        assertTrue(MotionWriter.Step.FIXING in steps)
        repeat(2) {
            val task = task()
            assertEquals(sheet, section(task, "style_sheet"))
            assertEquals(first, section(task, "first_widget"))
            assertTrue(task, """{ "type": "weather", "place": "Pune, India" }""" in task && "The size is 170 x 170." in task)
            assertFalse("only its own part", "open:battery" in task)
        }
        answer(first)
        writer.draw(connection, set, Member(CLOCK), null, drawing("Old clock"))
        val redrawn = task()
        assertTrue(redrawn, "<first_widget>" !in redrawn && "Old clock" in section(redrawn, "current_widget") && "in the new style" in redrawn)
    }

    @Test fun `never more than two requests at a time`() = runBlocking {
        val now = AtomicInteger()
        val most = AtomicInteger()
        internet.server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                most.accumulateAndGet(now.incrementAndGet(), ::maxOf)
                Thread.sleep(150)
                now.decrementAndGet()
                return FakeInternet.response(chat(drawing("Any")))
            }
        }
        val written = Part.entries.take(6).map { async(Dispatchers.IO) { writer.draw(connection, set, Member(it), drawing("First"), null) } }.awaitAll()
        assertTrue(written.all { it is Written.Ready })
        assertEquals(2, most.get())
    }

    @Test fun `a place without weather is noticed before anything is paid for`() = runBlocking {
        sent = { FetchResult.Failure("There is no place called ${(it as WeatherSource).place}") }
        assertEquals("There is no place called Pune, India", writer.problem(set))
        assertNull(writer.problem(set.copy(members = listOf(Member(CLOCK), Member(BATTERY)))))
        assertTrue(internet.addresses.isEmpty())
    }

    @Test fun `for another app everything is one text, and one answer has all of it`() {
        val start = set.copy(style = null, edition = 0)
        val prompt = writer.prompt(start, start.missing, restyles = false, emptyMap())
        assertTrue(prompt, "First write the style sheet" in prompt && "- 170 x 170: the weather" in prompt && "- 360 x 170: what comes next" in prompt)
        assertTrue(prompt.endsWith("""{ "style": the style sheet, "widgets": [ the drawings, in this order ] }"""))

        // In another order than they were asked for.
        val answer = """Sure: { "style": $sheet, "widgets": [ ${drawing("W", "weather")}, ${drawing("C")}, ${drawing("K", "calendar")}, ${drawing("B", "device")} ] } Enjoy."""
        val found = SetWriter.find(answer, start.members)
        assertEquals(sheet, found.style)
        assertEquals(listOf("C", "W", "B", "K"), listOf(CLOCK, WEATHER, BATTERY, CALENDAR).map { parseOrNull(found.drawings.getValue(it)).at("name").string })

        val cut = SetWriter.find(answer.replace("\"name\":\"W\"", "\"name\":W W").substringBefore(",\"draw\":[{\"type\":\"group\",\"draw\":[{\"type\":\"circle\",\"r\":5,\"fill\":\"#FFFFFF\"}]}]} ] }"), start.members)
        assertEquals("what is whole counts, and nothing takes the place of what is missing", mapOf(CLOCK to drawing("C"), CALENDAR to drawing("K", "calendar")), cut.drawings)
        assertTrue(SetWriter.find("I cannot do that. {\"a\": 1}", start.members).run { style == null && drawings.isEmpty() })
    }

    @Test fun `the rest of a set can be asked for alone`() {
        val half = set.with(Member(CLOCK, id = "1", edition = 1))
        assertEquals(listOf(WEATHER, BATTERY, CALENDAR), half.missing.map { it.part })
        val prompt = writer.prompt(half, half.missing, restyles = false, mapOf(CLOCK to drawing("Harbour clock")))
        assertTrue(prompt, "First write the style sheet" !in prompt && "Harbour clock" in section(prompt, "first_widget") && sheet == section(prompt, "style_sheet"))
        assertTrue(prompt.endsWith("""{ "widgets": [ the drawings, in this order ] }"""))
        assertFalse(prompt, "- 360 x 170: the time" in prompt)

        val again = writer.prompt(half.copy(changes = listOf("Warmer")), half.members, restyles = true, mapOf(CLOCK to drawing("Harbour clock")))
        assertTrue(again, "First write the style sheet" in again && "Harbour clock" in section(again, "current_clock") && "<first_widget>" !in again)
    }

    @Test fun `a set is still there after it was put away`() {
        val kept = set.with(Member(CLOCK, id = "1", edition = 1)).copy(changes = listOf("Warmer"))
        assertEquals(kept, WidgetSet.decode(kept.encode()))
        assertTrue("what is written down does not depend on names in the code", "\"part\":\"clock\"" in kept.encode())
        assertNull(WidgetSet.decode("{"))
        assertNull(WidgetSet().name)
        assertEquals(listOf(Member(DATE)), WidgetSet(members = listOf(Member(DATE))).missing)
    }
}
