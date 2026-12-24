package dev.tessera.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

class TemplateEditsTest {
    private val format = FormatContext(Locale.US, ZoneId.of("UTC"), System.currentTimeMillis())
    private val url = "https://a.example"

    // Cut down from real responses.
    private val gold = """{"pax-gold":{"inr":335385,"inr_24h_change":0.8621590397063043}}"""
    private val fund = """{"meta":{"fund_house":"PPFAS Mutual Fund","scheme_type":"Open Ended Schemes","scheme_code":122639,"scheme_name":"Parag Parikh Flexi Cap Fund - Direct Plan - Growth",
        "isin_growth":"INF879O01027","isin_div_reinvestment":null},"data":[{"date":"23-12-2026","nav":"96.32450"},{"date":"22-12-2026","nav":"96.10110"}],"status":"SUCCESS"}"""
    private val status = """{"page":{"id":"kctbh9vrtdwd","name":"GitHub","url":"https://www.githubstatus.com","time_zone":"Etc/UTC","updated_at":"2026-12-24T17:39:05.462Z"},
        "components":[{"id":"8l4ygp009s5s","name":"Git Operations","status":"operational","created_at":"2017-01-31T20:05:05.370Z","position":1,"description":"Performance of git clones, pulls, pushes, and associated operations","showcase":true,"start_date":null,"group_id":null},
        {"id":"0l2p9nhqnxpd","name":"Visit www.githubstatus.com for more information","status":"operational","created_at":"2018-12-05T19:39:40.838Z","position":3,"description":null,"showcase":false,"start_date":null,"group_id":null}],
        "incidents":[],"scheduled_maintenances":[],"status":{"indicator":"none","description":"All Systems Operational"}}"""
    private val commits = """[{"sha":"1f2e","node_id":"C_kw","commit":{"author":{"name":"Ada","email":"a@x.example","date":"2026-12-22T09:00:00Z"},"message":"Fix a leak\n\nIn the pool","comment_count":0},
        "url":"https://api.github.com/repos/x/y/commits/1f2e","html_url":"https://github.com/x/y/commit/1f2e","author":{"login":"ada","id":1}},
        {"sha":"3d4c","node_id":"C_kx","commit":{"author":{"name":"Grace","email":"g@x.example","date":"2026-12-21T09:00:00Z"},"message":"Update","comment_count":2},
        "url":"https://api.github.com/repos/x/y/commits/3d4c","html_url":"https://github.com/x/y/commit/3d4c","author":null}]"""
    private val chart = """{"prices":[[1766500000000,87000.5],[1766503600000,87100.25],[1766507200000,86950]],"total_volumes":[[1766500000000,1],[1766503600000,2]]}"""
    private val coins = """[{"id":"bitcoin","symbol":"btc","name":"Bitcoin","image":"https://x.example/b.png","current_price":87000.12,"market_cap":1736000000000,"price_change_24h":-512.4,
        "price_change_percentage_24h":-0.58,"last_updated":"2026-12-24T17:39:05.462Z"},{"id":"ethereum","symbol":"eth","name":"Ethereum","image":null,"current_price":2950,"market_cap":350000000000,"price_change_24h":12,"price_change_percentage_24h":0.41,"last_updated":"2026-12-24T17:39:05.462Z"}]"""
    private val awkward = """{"it's":{"a \"b\"":1,"mixed ' and \"":2},"a.b":{"c d":[1,2,3]},"x-y":"text","24h":7,"}}":"braces","a|b":true,"{{":null,"":5,"é":6,"]":[],"$":[[]],"nested":[[1,"a"],[2,"b"]],"deep":{"rows":[{"k-1":{"v 2":"x"}},{"k-1":{"v 2":"y"}}]}}"""
    private val everyResponse = listOf(gold, fund, status, commits, chart, coins, awkward, "[]", "3", "\"text\"", "null", "[null,null]", """{"a":{}}""")

    private fun parse(json: String): WidgetTemplate = when (val result = TemplateParser.parse(json)) {
        is ParseResult.Valid -> result.template
        is ParseResult.Invalid -> throw AssertionError(result.errors.joinToString("\n") + "\n" + json)
    }

    private fun template(card: String, sources: String = """"s": { "type": "rest", "url": "$url" }""") =
        """{ "name": "My widget", "sources": { $sources }, "layout": $card }"""

    private val metric = """{ "type": "metric", "label": "L", "value": "1", "tap": "none", "colors": { "value": "red" } }"""
    private val text = """{ "type": "text", "title": "T", "text": "Hello" }"""
    private val list = """{ "type": "list", "title": "Mine", "items": "${'$'}s", "limit": 3, "row": { "title": "x" } }"""
    private val photo = """{ "type": "photo", "image": "https://img.example/1.jpg" }"""

    private fun node(data: String, vararg labels: String, source: String = "s") =
        labels.fold(JsonNode.root(source, Json.parseToJsonElement(data))) { node, label -> node.children.first { it.label == label } }

    private fun everyNode(node: JsonNode): List<JsonNode> = listOf(node) + node.children.flatMap(::everyNode)
    private fun evaluate(expression: String, data: JsonElement) =
        Expression.parse(expression).evaluate(Scope(mapOf("s" to SourceSnapshot(data, format.now)), "s"), format)

    @Test fun `every place in a response can be read back by its expression`() {
        everyResponse.forEach { response ->
            val data = Json.parseToJsonElement(response)
            everyNode(JsonNode.root("s", data)).filter { it.expression.isNotEmpty() && it.value.toString() != "null" }.forEach { node ->
                val found = evaluate(node.expression, data)
                assertEquals(node.expression, node.value, if (node.isColumn) JsonArray(found) else found.single())
                // The same path has to survive inside a text too.
                assertEquals(1, BoundText.parse("{{ ${node.expression} }}").parts.size)
            }
        }
        val quotes = node(awkward, "it's")
        assertEquals(listOf("""${'$'}s["it's"]['a "b"']""", ""), quotes.children.map { it.expression })
        assertTrue("shown but out of reach", TemplateEdits.slotsFor(template(metric), 0, quotes.children[1]).isEmpty())
    }

    @Test fun `large responses are cut short`() {
        val node = JsonNode.root("s", JsonArray(List(5000) { Json.parseToJsonElement("""{"a":$it}""") }))
        assertEquals("5000 items", node.summary)
        assertEquals("the first hundred, and all of them together", 101, node.children.size)
        assertEquals("1 field", node.children[1].summary)
        assertEquals("0, 1, 2, 3", node.children[0].children.single().summary)
        assertEquals(100, JsonNode.root("s", JsonObject((1..5000).associate { "k$it" to Json.parseToJsonElement("1") })).children.size)
    }

    @Test fun `whatever is picked, the template stays valid`() {
        val decks = listOf(metric, text, list, photo).map { template(it) } +
            template("""{ "type": "deck", "cards": [$metric, $text, $list, $photo] }""")
        var count = 0
        for (json in decks) for (response in everyResponse) for (node in everyNode(node(response))) {
            parse(json).cards.indices.forEach { card ->
                val slots = TemplateEdits.slotsFor(json, card, node)
                Slot.entries.forEach { slot ->
                    val before = parse(json)
                    val after = parse(TemplateEdits.bind(json, card, slot, node))
                    val label = "${node.expression} as $slot on card $card"
                    if (slot in slots) assertTrue(label, before != after) else assertEquals(label, before, after)
                    assertEquals(before.cards.filterIndexed { i, _ -> i != card }, after.cards.filterIndexed { i, _ -> i != card })
                    count++
                }
            }
        }
        assertTrue("$count", count > 5000)
    }

    private fun bound(data: String, slot: Slot, vararg labels: String, card: String = metric): Card {
        val node = node(data, *labels)
        assertTrue("$slot for ${node.expression}", slot in TemplateEdits.slotsFor(template(card), 0, node))
        return parse(TemplateEdits.bind(template(card), 0, slot, node)).cards.single()
    }

    @Test fun `values get a filter that suits them`() {
        fun value(data: String, vararg labels: String) = (bound(data, Slot.VALUE, *labels) as MetricCard).value
        assertEquals("{{ \$s['pax-gold'].inr | currency:INR }}", value(gold, "pax-gold", "inr"))
        assertEquals("{{ \$s['pax-gold'].inr_24h_change | signed:2 }}%", value(gold, "pax-gold", "inr_24h_change"))
        assertEquals("{{ \$s.data[0].nav | number }}", value(fund, "data", "[0]", "nav"))
        assertEquals("not a real date for any filter", "{{ \$s.data[0].date }}", value(fund, "data", "[0]", "date"))
        assertEquals("a code is not an amount", "{{ \$s.meta.scheme_code }}", value(fund, "meta", "scheme_code"))
        assertEquals("{{ \$s.meta.scheme_name }}", value(fund, "meta", "scheme_name"))
        assertEquals("{{ \$s.page.updated_at | ago }}", value(status.replace("2026-12-24T17:39:05.462Z", java.time.Instant.now().toString()), "page", "updated_at"))
        assertEquals("{{ \$s.components[0].created_at | date:d MMM yyyy }}", value(status, "components", "[0]", "created_at"))
        assertEquals("{{ \$s.components[0].showcase ? 'Yes' : 'No' }}", value(status, "components", "[0]", "showcase"))
        assertEquals("{{ \$s.incidents | count }}", value(status, "incidents"))
        assertEquals("{{ \$s[0].market_cap | number }}", value(coins, "[0]", "market_cap"))
        assertEquals("{{ \$s[0].price_change_percentage_24h | signed:2 }}%", value(coins, "[0]", "price_change_percentage_24h"))
        assertEquals("{{ \$s[0].price_change_24h | signed:2 }}", value(coins, "[0]", "price_change_24h"))
        assertEquals("{{ \$s[0].commit.message | line }}", value(commits, "[0]", "commit", "message"))
        assertEquals("{{ \$s.next | date:EEE HH:mm }}", value("""{"next":4102444800000}""".replace("4102444800000", "${format.now + 86_400_000}"), "next"))
        assertEquals("{{ \$s.humidity | percent }}", value("""{"humidity":61}""", "humidity"))
        assertEquals("too small to round", "{{ \$s.price }}", value("""{"price":0.00001234}""", "price"))
    }

    @Test fun `each slot fills its own part of the card`() {
        val price = arrayOf("[0]", "current_price")
        val delta = bound(coins, Slot.DELTA, "[0]", "price_change_percentage_24h") as MetricCard
        assertEquals("{{ \$s[0].price_change_percentage_24h | signed:2 }}%", delta.delta)
        assertEquals("the rest is kept", listOf("L", "1", "none", "red"), listOf(delta.label, delta.value, delta.tap, delta.colors?.value))
        assertEquals(Chart(track = "\$s[0].current_price"), (bound(coins, Slot.TRACK, *price) as MetricCard).chart)
        assertEquals("the price, not the time", Chart(values = "\$s.prices[*][1]"), (bound(chart, Slot.CHART, "prices") as MetricCard).chart)
        assertEquals(Chart(values = "\$s.data[*].nav"), (bound(fund, Slot.CHART, "data") as MetricCard).chart)
        assertEquals(Chart(values = "\$s[*].market_cap"), (bound(coins, Slot.CHART, "Every item", "market_cap") as MetricCard).chart)
        assertEquals("{{ \$s[0].name }}", (bound(coins, Slot.LABEL, "[0]", "name", card = text) as TextCard).title)

        val fromText = bound(coins, Slot.CAPTION, "[0]", "name", card = text) as MetricCard
        assertEquals(listOf("T", "Hello", "{{ \$s[0].name }}"), listOf(fromText.label, fromText.value, fromText.caption))
        assertEquals("{{ \$s[0].image }}", (bound(coins, Slot.VALUE, "[0]", "image", card = photo) as PhotoCard).image)

        val withTrack = TemplateEdits.bind(template(metric), 0, Slot.TRACK, node(coins, *price))
        val both = parse(TemplateEdits.bind(withTrack, 0, Slot.CHART, node(chart, "prices", source = "s"))).cards.single() as MetricCard
        assertNull("a chart is one or the other", both.chart!!.track)
    }

    @Test fun `counters fill up to their goal and draw bars`() {
        val source = CounterSource("water", 8.0)
        val json = TemplateEdits.putSource(template(metric, ""), "water", source)
        val data = JsonNode.root("water", source.sampleData!!)
        fun bind(slot: Slot, label: String) = parse(TemplateEdits.bind(json, 0, slot, data.children.first { it.label == label })).cards.single() as MetricCard
        assertEquals(Progress("{{ \$water.value }}", "{{ \$water.goal }}"), bind(Slot.PROGRESS, "value").progress)
        assertEquals(Chart(values = "\$water.history", kind = ChartKind.BARS), bind(Slot.CHART, "history").chart)
    }

    private fun rows(source: Source, data: JsonElement, vararg labels: String): Pair<ListCard, RenderedCard.Rows> {
        val json = TemplateEdits.putSource(template(metric, ""), "s", source)
        val node = labels.fold(JsonNode.root("s", data)) { node, label -> node.children.first { it.label == label } }
        val template = parse(TemplateEdits.bind(json, 0, Slot.LIST, node))
        val rendered = Renderer.render(template, mapOf("s" to SourceSnapshot(data, format.now)), format)
        return template.cards.single() as ListCard to rendered.cards.single() as RenderedCard.Rows
    }

    @Test fun `lists show the fields that matter`() {
        fun rest(data: String, vararg labels: String) = rows(RestSource(url), Json.parseToJsonElement(data), *labels)
        val (components, shown) = rest(status, "components")
        assertEquals("Components", components.title)
        assertEquals(RowTemplate("{{ @.name }}", "{{ @.description }}", "{{ @.status }}"), components.row)
        assertEquals("Git Operations", shown.rows.first().title)

        assertEquals(
            RowTemplate("{{ @.commit.message | line }}", "{{ @.author.login }}", "{{ @.commit.author.date | ago }}", "{{ @.html_url }}"),
            rest(commits).first.row,
        )
        assertEquals(RowTemplate("{{ @.name }}", "{{ @.symbol }}", "{{ @.current_price | number }}"), rest(coins).first.row)
        assertEquals(RowTemplate("{{ @.date }}", null, "{{ @.nav | number }}"), rest(fund, "data").first.row)
        assertEquals("{{ @ }}", rest("""{"tags":["a","b"]}""", "tags").first.row.title)

        val weather = WeatherSource("Pune")
        assertEquals(RowTemplate("{{ @.date | date:EEE d MMM }}", "{{ @.text }}", "{{ @.high | number:0 }}°"), rows(weather, weather.sampleData!!, "days").first.row)
        val feed = FeedSource(url)
        assertEquals(RowTemplate("{{ @.title }}", "{{ @.author }}", "{{ @.date | ago }}", "{{ @.link }}"), rows(feed, feed.sampleData!!, "items").first.row)
        val calendar = CalendarSource()
        assertEquals(RowTemplate("{{ @.title }}", "{{ @.location }}", "{{ @.start | date:EEE HH:mm }}"), rows(calendar, calendar.sampleData!!, "events").first.row)
    }

    @Test fun `a list that is pointed elsewhere keeps its title`() {
        val card = parse(TemplateEdits.bind(template(list), 0, Slot.LIST, node(status, "components"))).cards.single() as ListCard
        assertEquals(listOf("Mine", 3, "\$s.components"), listOf(card.title, card.limit, card.items))
    }

    @Test fun `source names come from the host or a word`() {
        val json = template(metric, """"coingecko": { "type": "device" }, "coingecko2": { "type": "device" }""")
        mapOf(
            "https://api.coingecko.com/api/v3?x=1.5" to "coingecko3", "news.bbc.co.uk" to "bbc", "api.open-meteo.com" to "open_meteo", "Water intake!" to "water_intake",
            "3 cups" to "_3_cups", "पानी" to "data", "" to "data", "x.com" to "x", "..." to "data",
        ).forEach { (wish, name) -> assertEquals(wish, name, TemplateEdits.freeName(json, wish)) }
    }

    @Test fun `a second source gives the first its name everywhere`() {
        val json = """{ "name": "T", "sources": { "a": { "type": "static", "data": { "x": 1, "s": "${'$'}.x" } } },
            "alerts": [{ "when": "${'$'}.x > 1 || $ == '$'", "message": "{{ $.x }} costs $.5" }],
            "layout": { "type": "list", "title": "{{ $.x | default:$ }} {{ ($.x) + $['y'] + '$' }} $.x", "items": "$[*]", "row": { "title": "{{ @.t }} {{ $@updated | ago }}" } } }"""
        val after = parse(TemplateEdits.putSource(json, "b", DeviceSource))
        assertEquals(listOf("a", "b"), after.sources.keys.toList())
        assertEquals(parse(json).sources["a"], after.sources["a"])
        assertEquals(Alert("\$a.x > 1 || \$a == '$'", "{{ \$a.x }} costs $.5"), after.alerts.single())
        val card = after.cards.single() as ListCard
        assertEquals("{{ \$a.x | default:$ }} {{ (\$a.x) + \$a['y'] + '$' }} $.x", card.title)
        assertEquals("\$a[*]", card.items)
        assertEquals("{{ @.t }} {{ \$a@updated | ago }}", card.row.title)
        assertEquals("replacing the only source changes nothing else", parse(json).layout, parse(TemplateEdits.putSource(json, "a", DeviceSource)).layout)
    }

    @Test fun `removing a source takes everything that reads it`() {
        val json = """{ "name": "T", "sources": { "a": { "type": "counter", "id": "a" }, "b": { "type": "rest", "url": "$url" } },
          "alerts": [{ "when": "${'$'}a.value > 1", "message": "x" }, { "when": "${'$'}b.x > 1", "message": "y" }],
          "layout": { "type": "deck", "cards": [
            { "type": "metric", "label": "${'$'}a in words", "value": "{{ ${'$'}a.value }} of {{ ${'$'}b.x }}", "delta": "{{ ${'$'}a.value }}", "caption": "{{ ${'$'}b.y }}",
              "colors": { "value": "{{ ${'$'}a.value > 1 ? 'red' : '' }}", "accent": "blue" }, "chart": { "values": "${'$'}a.history" }, "progress": { "value": "1", "max": "{{ ${'$'}a.goal }}" },
              "buttons": [{ "label": "+", "tap": "add:a" }, { "label": "Go", "tap": "refresh" }], "tap": "add:a:2" },
            { "type": "list", "title": "List", "items": "${'$'}a.history", "row": { "title": "x", "color": "{{ ${'$'}b.c }}" }, "tap": "none" },
            { "type": "photo", "image": "https://img.example/{{ ${'$'}a.value }}.jpg" },
            { "type": "list", "title": "Other", "items": "${'$'}b", "row": { "title": "{{ @.x }}{{ ${'$'}a.value }}", "subtitle": "{{ ${'$'}a.value }}" } },
            { "type": "text", "text": "{{ '${'$'}a' }}" }
          ] } }"""
        assertEquals(listOf("card 1", "card 2", "card 3", "card 4", "an alert"), TemplateEdits.usesOf(json, "a"))
        val after = parse(TemplateEdits.removeSource(json, "a"))
        assertEquals(setOf("b"), after.sources.keys)
        assertEquals(listOf("y"), after.alerts.map { it.message })
        assertEquals(
            listOf(
                MetricCard("\$a in words", "— of {{ \$b.x }}", caption = "{{ \$b.y }}", colors = CardColors(accent = "blue"), buttons = listOf(CardButton("Go", "refresh"))),
                TextCard("—", "List", tap = "none"),
                TextCard("—"),
                ListCard("Other", "\$b", RowTemplate("{{ @.x }}—")),
                TextCard("{{ '\$a' }}"),
            ),
            after.cards,
        )
        val empty = parse(TemplateEdits.removeSource(TemplateEdits.removeSource(json, "a"), "b"))
        assertTrue(empty.sources.isEmpty() && empty.alerts.isEmpty())
        assertEquals(parse(json), parse(TemplateEdits.removeSource(json, "nope")))
    }

    @Test fun `the only source is found without its name`() {
        val json = """{ "name": "T", "sources": { "a": { "type": "device" } }, "layout": { "type": "text", "text": "{{ $.battery.level }}" } }"""
        assertEquals(listOf("card 1"), TemplateEdits.usesOf(json, "a"))
        assertEquals(TextCard("—"), parse(TemplateEdits.removeSource(json, "a")).layout)
    }

    @Test fun `alerts are added and removed`() {
        val alert = Alert("\$s.x > 1", "High", everyMinutes = 30)
        val json = TemplateEdits.addAlert(TemplateEdits.addAlert(template(metric), alert), alert.copy(message = "Second"))
        assertEquals(listOf("High", "Second"), parse(json).alerts.map { it.message })
        assertEquals(listOf("Second"), parse(TemplateEdits.removeAlert(json, 0)).alerts.map { it.message })
        assertEquals(listOf("name", "sources", "alerts", "layout"), (Json.parseToJsonElement(json) as JsonObject).keys.toList())
    }

    @Test fun `text that cannot be read is handed back`() {
        listOf("", "{", "[]", """{ "name": "T" }""").forEach { json ->
            assertEquals(json, TemplateEdits.putSource(json, "a", DeviceSource))
            assertEquals(json, TemplateEdits.removeSource(json, "a"))
            assertEquals(json, TemplateEdits.bind(json, 0, Slot.VALUE, node(gold, "pax-gold", "inr")))
            assertEquals("gold", TemplateEdits.freeName(json, "gold"))
        }
    }
}
