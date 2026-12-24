package dev.tessera.core

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.util.Locale

class TemplateTest {
    private val format = FormatContext(Locale.US, ZoneId.of("UTC"), 1_700_000_000_000L)

    private fun valid(json: String) = when (val result = TemplateParser.parse(json)) {
        is ParseResult.Valid -> result
        is ParseResult.Invalid -> throw AssertionError(result.errors.joinToString("\n"))
    }

    private fun firstError(json: String) = (TemplateParser.parse(json) as ParseResult.Invalid).errors.first()

    private fun widget(layout: String, sources: String = "{}", extra: String = "") =
        """{ "name": "T", $extra
          "sources": $sources,
          "layout": $layout
        }"""

    private fun snapshot(json: String) = SourceSnapshot(Json.parseToJsonElement(json), format.now)

    @Test fun everyBundledPresetIsValid() {
        val presets = File("../app/src/main/assets/presets").listFiles { file -> file.extension == "json" }!!
        assertTrue(presets.size >= 5)
        presets.forEach { file ->
            val result = TemplateParser.parse(file.readText())
            assertTrue("${file.name}: $result", result is ParseResult.Valid && result.warnings.isEmpty())
        }
    }

    @Test fun reportsJsonSyntaxWithTheLine() {
        assertEquals(3, firstError("{\n \"name\": \"x\",\n oops\n}").line)
        assertEquals("The template is empty", firstError("  ").message)
        assertEquals("The template is over 64 KB", firstError(widget("""{ "type": "text", "text": "${"x".repeat(70_000)}" }""")).message)
        assertTrue(TemplateParser.parse("[]") is ParseResult.Invalid)
        assertTrue(TemplateParser.parse("not json") is ParseResult.Invalid)
    }

    @Test fun reportsSchemaProblemsInPlainWords() {
        val typo = firstError("{ \"name\": \"T\",\n\"layout\": { \"type\": \"metric\",\n\"lable\": \"x\", \"value\": \"1\" } }")
        assertEquals("Unknown key \"lable\"", typo.message)
        assertEquals(3, typo.line)

        assertTrue(firstError(widget("""{ "type": "metrc", "value": "1" }""")).message.startsWith("Unknown type \"metrc\""))
        assertTrue(firstError(widget("""{ "value": "1" }""")).message.contains("missing its \"type\""))
        assertEquals("Missing \"value\"", firstError(widget("""{ "type": "metric", "label": "x" }""")).message)
        assertEquals("Unknown value \"drak\"", firstError(widget("""{ "type": "text", "text": "x" }""", extra = """"theme": { "mode": "drak" },""")).message)
    }

    @Test fun reportsBindingsWithTheirPathAndLine() {
        val issue = firstError("{ \"name\": \"T\", \"layout\": {\n \"type\": \"text\",\n \"text\": \"{{ \$btc.price }}\" } }")
        assertEquals("There is no source called \"btc\"", issue.message)
        assertEquals("layout.text", issue.path)
        assertEquals(3, issue.line)
    }

    @Test fun rejectsUnsafeOrImpossibleSettings() {
        fun rest(url: String, more: String = "") = """{ "a": { "type": "rest", "url": "$url"$more } }"""
        val text = """{ "type": "text", "text": "x" }"""
        assertEquals("sources.a.url", firstError(widget(text, rest("http://example.com"))).path)
        assertEquals("sources.a.url", firstError(widget(text, rest("file:///etc/hosts"))).path)
        assertEquals("sources.a.url", firstError(widget(text, rest("https://bad host/"))).path)
        assertEquals("sources.a.refreshMinutes", firstError(widget(text, rest("https://example.com", """, "refreshMinutes": 1"""))).path)
        assertEquals("sources.a.headers.X-Key", firstError(widget(text, rest("https://example.com", """, "headers": { "X-Key": "a\nb" }"""))).path)
        assertEquals("layout.tap", firstError(widget("""{ "type": "text", "text": "x", "tap": "intent:#Intent;end" }""")).path)
        assertEquals("layout.cards", firstError(widget("""{ "type": "deck", "cards": [$text] }""")).path)
        assertEquals("layout.cards[1].text", firstError(widget("""{ "type": "deck", "cards": [$text, { "type": "text", "text": "{{ @.x }}" }] }""")).path)
        assertEquals("schema", firstError(widget(text, extra = """"schema": 2,""")).path)
        assertEquals("theme.accent", firstError(widget(text, extra = """"theme": { "accent": "red" },""")).path)
    }

    @Test fun bareRootNeedsExactlyOneSource() {
        val text = """{ "type": "text", "text": "{{ $.x }}" }"""
        valid(widget(text, """{ "a": { "type": "device" } }"""))
        assertTrue(firstError(widget(text)).message.contains("exactly one source"))
    }

    @Test fun rendersMetric() {
        val template = valid(
            widget(
                """{ "type": "metric", "label": "BTC", "value": "{{ ${'$'}btc.usd | currency:USD }}", "delta": "{{ ${'$'}btc.ch | signed:1 }}%",
                    "caption": "{{ ${'$'}btc.none }}", "progress": { "value": "{{ ${'$'}btc.p }}", "max": "50" } }""",
                """{ "btc": { "type": "rest", "url": "https://example.com" } }""",
            ),
        ).template
        val card = Renderer.render(template, mapOf("btc" to snapshot("""{"usd":64123.4,"ch":-1.26,"p":"25"}""")), format).cards.single()
            as RenderedCard.Metric
        assertEquals("$64,123", card.value)
        assertEquals("-1.3%", card.delta)
        assertEquals(Trend.DOWN, card.trend)
        assertNull("A caption with no data is left out", card.caption)
        assertEquals(0.5f, card.progress!!, 0.001f)

        val empty = Renderer.render(template, emptyMap(), format).cards.single() as RenderedCard.Metric
        assertEquals("—", empty.value)
        assertNull(empty.delta)
        assertNull(empty.progress)
    }

    @Test fun rendersRowsAndChecksLinksFromTheResponse() {
        val template = valid(
            widget(
                """{ "type": "list", "title": "PRs ({{ ${'$'}gh | count }})", "items": "${'$'}gh", "limit": 2,
                    "row": { "title": "{{ @.t }}", "trailing": "{{ @.n }}", "tap": "{{ @.url }}" } }""",
                """{ "gh": { "type": "rest", "url": "https://example.com" } }""",
            ),
        ).template
        val data = snapshot("""[{"t":"A","n":1,"url":"https://a.example"},{"t":"B","url":"javascript:alert(1)"},{"t":"C"}]""")
        val card = Renderer.render(template, mapOf("gh" to data), format).cards.single() as RenderedCard.Rows
        assertEquals("PRs (3)", card.title)
        assertEquals(listOf("A", "B"), card.rows.map { it.title })
        assertEquals(TapAction.OpenUrl("https://a.example"), card.rows[0].tap)
        assertEquals(TapAction.None, card.rows[1].tap)
        assertNull(card.rows[1].trailing)
    }

    @Test fun rendersTheDailyDeck() {
        val template = valid(File("../app/src/main/assets/presets/01-daily-deck.json").readText()).template
        val device = snapshot("""{"battery":{"level":81,"charging":false},"alarm":{"next":null}}""")
        val cards = Renderer.render(template, mapOf("phone" to device), format).cards
        assertEquals("1,290", (cards[2] as RenderedCard.Metric).value)
        assertEquals(1290f / 2200f, (cards[2] as RenderedCard.Metric).progress!!, 0.001f)
        assertEquals("81%", (cards[3] as RenderedCard.Metric).value)
        assertEquals("Alarm off", (cards[3] as RenderedCard.Metric).caption)
        assertEquals(60, template.rotateMinutes)
    }

    @Test fun samplesAreForPreviewsOnly() {
        val template = valid(File("../app/src/main/assets/presets/02-gold.json").readText()).template
        fun value(data: Map<String, SourceSnapshot>, samples: Boolean) =
            (Renderer.render(template, data, format, samples).cards.single() as RenderedCard.Metric).value
        val real = mapOf("gold" to snapshot("""{"pax-gold":{"inr":5}}"""))
        assertEquals("—", value(emptyMap(), samples = false))
        assertEquals("₹384,250", value(emptyMap(), samples = true))
        assertEquals("₹5.00", value(real, samples = true))
    }

    @Test fun encodingRoundTrips() {
        File("../app/src/main/assets/presets").listFiles()!!.forEach { file ->
            val template = valid(file.readText()).template
            assertEquals(template, valid(TemplateParser.encode(template)).template)
        }
    }
}
