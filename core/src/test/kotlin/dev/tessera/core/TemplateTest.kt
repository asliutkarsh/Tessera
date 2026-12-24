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
        assertEquals("Unknown value \"drak\". Use dark, light, oled, system", firstError(widget("""{ "type": "text", "text": "x" }""", extra = """"theme": { "mode": "drak" },""")).message)
    }

    @Test fun `says what to write instead of a wrong type, value or kind`() {
        fun problem(sources: String) = firstError("{ \"name\": \"T\", \"layout\": { \"type\": \"text\", \"text\": \"x\" }, \"sources\": {\n\"a\":\n$sources } }")
        assertTrue(problem("""{ "type": "wether" }""").message.contains("weather"))
        assertTrue("Only cards fit in a deck", "deck" !in firstError(widget("""{ "type": "deck", "cards": [{ "type": "grid" }] }""")).message)
        assertEquals("Unknown value \"hourly\". Use daily, weekly, monthly, never", problem("""{ "type": "counter", "id": "x", "resets": "hourly" }""").message)
        assertEquals("\"eight\" is not a number", problem("""{ "type": "counter", "id": "x", "goal": "eight" }""").message)
        assertEquals("This number is too large", problem("""{ "type": "steps", "goal": 1e999 }""").message)
        assertEquals("This has to be a whole number", problem("""{ "type": "calendar", "days": 1.5 }""").message)
        assertEquals(Issue("Missing \"place\"", "sources.a", line = 2), problem("""{ "type": "weather" }"""))
        assertEquals("This has to be a list, in [ ]", firstError(widget("""{ "type": "text", "text": "x" }""", extra = """"alerts": {},""")).message)
        assertEquals("This has to be an object, in { }", firstError(widget("""{ "type": "text", "text": "x", "colors": "red" }""")).message)
    }

    @Test fun `deep brackets are refused before they use up the stack`() {
        fun nested(levels: Int) = """{ "a": { "type": "static", "data": ${"[".repeat(levels)}"]"${"]".repeat(levels)} } }"""
        valid(widget("""{ "type": "text", "text": "${"[ \\\" {".repeat(200)}" }""", nested(50)))
        assertTrue(firstError(widget("""{ "type": "text", "text": "x" }""", nested(30_000))).message.contains("brackets"))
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

    private val line = """{ "type": "text", "text": "x" }"""

    /** The path of the first error, to check that each rule is there and points at the right place. */
    private fun assertRejected(path: String, layout: String = line, sources: String = "{}", extra: String = "", words: String = "") {
        val error = firstError(widget(layout, sources, extra))
        assertEquals("$error", path, error.path)
        assertTrue("$error", words in error.message)
    }

    private fun metric(more: String) = """{ "type": "metric", "label": "x", "value": "1", $more }"""

    @Test fun `new sources are checked`() {
        fun source(json: String) = """{ "a": { $json } }"""
        valid(
            widget(
                line,
                """{ "news": { "type": "feed", "url": "https://example.com/rss" }, "sky": { "type": "weather", "place": "Pune", "units": "imperial" },
                     "water": { "type": "counter", "id": "water", "goal": 8, "resets": "weekly" }, "walk": { "type": "steps" }, "cal": { "type": "calendar" } }""",
            ),
        )
        assertRejected("sources.a.url", sources = source(""""type": "feed", "url": "http://example.com/rss""""), words = "https")
        assertRejected("sources.a.refreshMinutes", sources = source(""""type": "feed", "url": "https://example.com", "refreshMinutes": 5"""))
        assertRejected("sources.a.refreshMinutes", sources = source(""""type": "weather", "place": "Pune", "refreshMinutes": 5"""))
        assertRejected("sources.a.place", sources = source(""""type": "weather", "place": " """"))
        assertRejected("sources.a.place", sources = source(""""type": "weather", "place": "${"x".repeat(81)}""""))
        assertRejected("sources.a.id", sources = source(""""type": "counter", "id": "My water""""))
        assertRejected("sources.a.goal", sources = source(""""type": "counter", "id": "water", "goal": 0"""))
        assertRejected("sources.a.goal", sources = source(""""type": "steps", "goal": -1"""))
        assertRejected("sources.a.days", sources = source(""""type": "calendar", "days": 15"""))
    }

    @Test fun `counters that share an id must agree`() {
        fun pair(first: String, second: String) =
            """{ "a": { "type": "counter", "id": "water"$first }, "b": { "type": "counter", "id": "water"$second } }"""
        valid(widget(line, pair(""", "goal": 8""", """, "goal": 8.0, "resets": "daily"""")))
        assertRejected("sources.b", sources = pair(""", "goal": 8""", ""), words = "same goal and resets")
        assertRejected("sources.b", sources = pair("", """, "resets": "never""""))
    }

    @Test fun `cards are checked for colours, charts, buttons and taps`() {
        val counter = """{ "water": { "type": "counter", "id": "water" }, "phone": { "type": "device" } }"""
        valid(
            widget(
                metric(
                    """"colors": { "value": "{{ ${'$'}water.value > 3 ? 'red' : '' }}", "accent": "#00ff00", "background": "" },
                       "chart": { "track": "${'$'}water.value", "days": 30, "kind": "bars" }, "tap": "add:water",
                       "buttons": [{ "label": "-", "tap": "add:water:-1" }, { "label": "+½", "tap": "add:water:0.5" }, { "label": "0", "tap": "reset:water" }]""",
                ),
                counter,
            ),
        )
        assertRejected("layout.colors.accent", metric(""""colors": { "accent": "pink" }"""), words = "red, orange")
        assertRejected("layout.colors.value", metric(""""colors": { "value": "{{ ${'$'}nope.x }}" }"""), words = "no source")
        assertRejected("layout.chart", metric(""""chart": { }"""))
        assertRejected("layout.chart", metric(""""chart": { "values": "${'$'}phone.a", "track": "${'$'}phone.a" }"""), counter)
        assertRejected("layout.chart.days", metric(""""chart": { "track": "${'$'}phone.a", "days": 91 }"""), counter)
        assertRejected("layout.chart.track", metric(""""chart": { "track": "{{ ${'$'}phone.a }}" }"""), counter, words = "without the {{ }}")
        assertRejected("layout.buttons", metric(""""buttons": [${List(4) { """{ "label": "$it", "tap": "none" }""" }.joinToString()}]"""))
        assertRejected("layout.buttons[0].label", metric(""""buttons": [{ "label": "", "tap": "none" }]"""))
        assertRejected("layout.buttons[0].tap", metric(""""buttons": [{ "label": "a", "tap": "add:tea" }]"""), counter, words = "no source")
        assertRejected("layout.tap", metric(""""tap": "add:phone""""), counter, words = "not a counter")
        listOf("0", "x", "", "NaN", "1e999", "{{ ${'$'}phone.a }}").forEach {
            assertRejected("layout.tap", metric(""""tap": "add:water:$it""""), counter, words = "not an amount")
        }
        val row = """"title": "x", "items": "${'$'}phone""""
        assertRejected("layout.row.color", """{ "type": "list", $row, "row": { "title": "x", "color": "Red" } }""", counter)
        assertRejected("layout.items", """{ "type": "list", "title": "x", "items": "${'$'}phone.a + @.b", "row": { "title": "x" } }""", counter, words = "inside \"row\"")
    }

    @Test fun `alerts are checked`() {
        val phone = """{ "phone": { "type": "device" } }"""
        fun alert(condition: String = "${'$'}phone.battery.level < 20", more: String = "") =
            """{ "when": "$condition", "message": "Low"$more }"""
        fun alerts(vararg all: String) = """"alerts": [${all.joinToString()}],"""
        valid(widget(line, phone, alerts(alert(more = """, "title": "Phone", "everyMinutes": 15"""))))
        assertRejected("alerts", line, phone, alerts(*Array(6) { alert() }))
        assertRejected("alerts[1].when", line, phone, alerts(alert(), alert("${'$'}phone.battery.level <")))
        assertRejected("alerts[0].when", line, phone, alerts(alert("{{ ${'$'}phone.battery.level }}")))
        assertRejected("alerts[0].everyMinutes", line, phone, alerts(alert(more = """, "everyMinutes": 5""")))
        assertRejected("alerts[0].message", line, phone, """"alerts": [{ "when": "true", "message": " " }],""")
    }

    @Test fun `keys work only in the address and headers of a rest source`() {
        fun rest(url: String, header: String = "x") = """{ "a": { "type": "rest", "url": "$url", "headers": { "X-Key": "$header" } } }"""
        valid(widget(line, rest("https://example.com/{{ secret.path }}?key={{secret.my_key}}", "Bearer {{ secret.token }}")))
        valid(widget(line, rest("https://example.com?key={{ secret.key }}")))
        listOf("https://{{ secret.host }}/", "https://example.com{{ secret.host }}/", "https://{{ secret.user }}@example.com/", "{{ secret.url }}").forEach {
            assertRejected("sources.a.url", sources = rest(it), words = "after the host")
        }
        assertRejected("sources.a.url", sources = rest("http://example.com/{{ secret.key }}"), words = "https")
        assertRejected("sources.a.url", sources = rest("https://example.com/{{ ${'$'}a.x }}"), words = "Only a key")
        assertRejected("sources.a.headers.X-Key", sources = rest("https://example.com/", "{{ secret.My-Key }}"), words = "Only a key")
        assertRejected("layout.text", """{ "type": "text", "text": "{{ secret.token }}" }""", words = "Keys work only")
        assertRejected("layout.tap", """{ "type": "text", "text": "x", "tap": "https://example.com/?{{ secret.token }}" }""", words = "Keys work only")
        assertRejected("sources.a.url", sources = """{ "a": { "type": "feed", "url": "https://example.com/?{{ secret.token }}" } }""")
    }

    @Test fun `a picture cannot carry private data to another site`() {
        val sources = """{ "me": { "type": "rest", "url": "https://api.example.com:8443", "headers": { "Authorization": "Bearer {{ secret.token }}" } },
            "cal": { "type": "calendar" }, "open": { "type": "rest", "url": "https://open.example.com" } }"""
        fun photo(image: String) = """{ "type": "photo", "image": "$image" }"""
        listOf(
            "https://api.example.com:8443/me.png?id={{ ${'$'}me.id }}",
            "https://elsewhere.example/{{ ${'$'}open.id }}.png",
            "https://elsewhere.example/pic.png?at={{ ${'$'}me@updated }}",
            "{{ ${'$'}me.avatar }}",
            "{{ ${'$'}me.avatar | default:https://elsewhere.example/none.png }}",
        ).forEach { valid(widget(photo(it), sources)) }
        listOf(
            "https://elsewhere.example/{{ ${'$'}me.id }}.png",
            "https://elsewhere.example/?{{ (${'$'}open.id + ${'$'}cal.next.title) | upper }}",
            "https://api.example.com/{{ ${'$'}me.id }}",
            "https://api.example.com:8443@elsewhere.example/{{ ${'$'}me.id }}",
            "https://api.example.com:8443{{ ${'$'}me.id }}",
            "https://elsewhere.example{{ ${'$'}me.id }}",
            "https://api.example.com:8443/{{ ${'$'}cal.next.title }}",
            "{{ 'https://elsewhere.example/?' + ${'$'}me.id }}",
            "{{ ${'$'}open.url }}{{ ${'$'}me.id }}",
            "{{ ${'$'}me.empty }}https://elsewhere.example/{{ ${'$'}me.id }}",
            "{{ ${'$'}me.nope | default:https://elsewhere.example/ }}{{ ${'$'}me.id }}",
            "{{ ${'$'}me.base }}/{{ ${'$'}cal.next.title }}",
            "{{ ${'$'}cal.next.location }}",
        ).forEach { assertRejected("layout.image", photo(it), sources, words = "private data") }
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

    @Test fun `colours follow the data, and anything that is not a colour is left to the theme`() {
        val sources = """{ "fund": { "type": "rest", "url": "https://example.com" } }"""
        val metric = valid(
            widget(
                metric(
                    """"colors": { "value": "{{ ${'$'}fund.nav < 90 ? 'red' : '' }}", "accent": "{{ ${'$'}fund.brand }}", "background": "#0a0B0c" }""",
                ),
                sources,
            ),
        ).template
        fun colors(data: String) = Renderer.render(metric, mapOf("fund" to snapshot(data)), format).cards.single().colors
        assertEquals(RenderedColors(WidgetColor.Named.RED, WidgetColor.Rgb(0x112233), WidgetColor.Rgb(0x0A0B0C)), colors("""{"nav":89,"brand":"#112233"}"""))
        assertEquals(RenderedColors(null, null, WidgetColor.Rgb(0x0A0B0C)), colors("""{"nav":91,"brand":"url(x)"}"""))
        assertEquals(RenderedColors(null, null, WidgetColor.Rgb(0x0A0B0C)), colors("{}"))

        val list = valid(
            widget(
                """{ "type": "list", "title": "x", "items": "${'$'}fund", "row": { "title": "{{ @.n }}", "color": "{{ @.n > 1 ? 'green' : 'gray' }}" } }""",
                sources,
            ),
        ).template
        val rows = Renderer.render(list, mapOf("fund" to snapshot("""[{"n":1},{"n":2},{}]""")), format).cards.single() as RenderedCard.Rows
        assertEquals(listOf(WidgetColor.Named.GRAY, WidgetColor.Named.GREEN, null), rows.rows.map { it.color })
    }

    @Test fun `taps and buttons count, but only when the template says so`() {
        val template = valid(
            widget(
                metric(
                    """"tap": "{{ ${'$'}api.tap }}", "buttons": [{ "label": "{{ ${'$'}api.size }} ml", "tap": "add:drinks:0.25" }, { "label": "Undo", "tap": "reset:drinks" },
                       { "label": "More", "tap": "add:drinks" }]""",
                ),
                """{ "api": { "type": "rest", "url": "https://example.com" }, "drinks": { "type": "counter", "id": "water", "resets": "weekly" } }""",
            ),
        ).template
        val card = Renderer.render(template, mapOf("api" to snapshot("""{"tap":"add:drinks:100","size":250}""")), format).cards.single() as RenderedCard.Metric
        assertEquals(TapAction.None, card.tap)
        assertEquals(
            listOf(
                RenderedButton("250 ml", TapAction.Count("water", CounterReset.WEEKLY, 0.25)),
                RenderedButton("Undo", TapAction.Count("water", CounterReset.WEEKLY, null)),
                RenderedButton("More", TapAction.Count("water", CounterReset.WEEKLY, 1.0)),
            ),
            card.buttons,
        )
    }

    @Test fun rendersTheDailyDeck() {
        val template = valid(File("../app/src/main/assets/presets/01-daily-deck.json").readText()).template
        val device = snapshot("""{"battery":{"level":81,"charging":false},"alarm":{"next":null}}""")
        val gym = snapshot("""{"value":0,"goal":1,"left":1,"streak":1,"best":4,"history":[1,1,0]}""")
        val food = snapshot("""{"value":1290,"goal":2200,"left":910,"streak":0,"best":0,"history":[1290]}""")
        val cards = Renderer.render(template, mapOf("phone" to device, "gym" to gym, "food" to food), format).cards
        assertEquals("1 day", (cards[1] as RenderedCard.Metric).value)
        assertEquals("Tap when you have been", (cards[1] as RenderedCard.Metric).caption)
        assertEquals("1,290", (cards[2] as RenderedCard.Metric).value)
        assertEquals("910 left today", (cards[2] as RenderedCard.Metric).caption)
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
