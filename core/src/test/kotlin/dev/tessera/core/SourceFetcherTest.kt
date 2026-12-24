package dev.tessera.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SourceFetcherTest {
    private val requests = mutableListOf<Request>()
    private var answer: (Request) -> Pair<Int, String> = { 200 to "{}" }
    private val fetcher = SourceFetcher(
        RestFetcher(
            OkHttpClient.Builder().addInterceptor { chain ->
                requests += chain.request()
                val (code, body) = answer(chain.request())
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message(body.take(20)).body(body.toResponseBody()).build()
            }.build(),
        ),
        secret = { name -> Secret(name, "api.example", "s3cret").takeIf { name == "mine" } },
    )

    private suspend fun fetch(source: NetworkSource) = fetcher.fetch(source).let { result ->
        assertTrue("$result", result is FetchResult.Success)
        Json.parseToJsonElement((result as FetchResult.Success).body.decodeToString()) as JsonObject
    }

    private fun geo(vararg places: String) = """{"results":[${places.joinToString()}]}"""
    private fun place(name: String, country: String, code: String, admin1: String, latitude: Double) =
        """{"name":"$name","latitude":$latitude,"longitude":1.5,"country_code":"$code","country":"$country","admin1":"$admin1"}"""

    /** What Open-Meteo sends for Pune at 23:15, cut down to three hours before and after. */
    private fun forecast(isDay: Int = 0, code: Int = 0): String {
        val hours = (0..167).map { hour -> "2026-12-%02dT%02d:00".format(24 + hour / 24, hour % 24) }.map { it.replace("2026-12-32", "2027-01-01") }
        fun column(value: (Int) -> Any?) = hours.indices.joinToString(prefix = "[", postfix = "]") { "${value(it)}" }
        return """{"latitude":18.5,"longitude":73.875,"utc_offset_seconds":19800,"timezone":"Asia/Kolkata",
            "current":{"time":"2026-12-24T23:15","interval":900,"temperature_2m":17.4,"apparent_temperature":16.9,"relative_humidity_2m":61,"wind_speed_10m":5.4,"weather_code":$code,"is_day":$isDay},
            "hourly":{"time":[${hours.joinToString { "\"$it\"" }}],"temperature_2m":${column { it / 10.0 }},"precipitation_probability":${column { if (it > 40) "null" else it }},
              "weather_code":${column { 61 }},"is_day":${column { 0 }}},
            "daily":{"time":["2026-12-24","2026-12-25"],"temperature_2m_max":[29.1,28.4],"temperature_2m_min":[14.2,13.9],"precipitation_probability_max":[0,null],
              "weather_code":[0,3],"sunrise":["2026-12-24T07:02","2026-12-25T07:03"],"sunset":["2026-12-24T18:04","2026-12-25T18:05"]}}"""
    }

    private fun answerWeather(places: String, forecast: String = forecast()) {
        answer = { request -> 200 to if (request.url.host.startsWith("geocoding")) places else forecast }
    }

    @Test fun `keys are added on the way out and never come back in a message`() = runTest {
        fetch(RestSource("https://api.example/x?k={{ secret.mine }}", mapOf("X-Api-Key" to "{{ secret.mine }}")))
        assertEquals("https://api.example/x?k=s3cret", requests.single().url.toString())
        assertEquals("s3cret", requests.single().header("X-Api-Key"))

        answer = { 401 to "s3cret is not valid" }
        assertEquals(FetchResult.Failure("HTTP 401"), fetcher.fetch(RestSource("https://api.example/{{ secret.mine }}")))
        assertEquals(FetchResult.Failure("The key mine is for api.example, not other.example"), fetcher.fetch(RestSource("https://other.example/{{ secret.mine }}")))
        assertEquals("nothing was sent to the other host", 2, requests.size)
    }

    @Test fun `feeds become JSON`() = runTest {
        answer = { 200 to "<rss><channel><title>T</title><item><title>One</title></item></channel></rss>" }
        assertEquals(Json.parseToJsonElement("""{"title":"T","items":[{"title":"One"}]}"""), fetch(FeedSource("https://f.example/rss")))
        answer = { 200 to "<!doctype html><p>Hello" }
        assertEquals(FetchResult.Failure("There is no RSS or Atom feed at this address"), fetcher.fetch(FeedSource("https://f.example/")))
        answer = { 200 to "<rss><channel><item><title>x</title><link href='https://f.example/${"a".repeat(600_000)}'/></item></channel></rss>" }
        assertEquals("too much for a row of the cache", FetchResult.Failure("The response is over 512 KB"), fetcher.fetch(FeedSource("https://f.example/")))
    }

    @Test fun `weather has names instead of parallel arrays`() = runTest {
        answerWeather(geo(place("Pune", "India", "IN", "Maharashtra", 18.51957)))
        val weather = fetch(WeatherSource("Pune"))
        assertEquals(
            Json.parseToJsonElement("""{"temp":17.4,"feels":16.9,"humidity":61,"wind":5.4,"text":"Clear","icon":"🌙"}"""),
            weather["now"],
        )
        assertEquals(
            Json.parseToJsonElement("""{"high":29.1,"low":14.2,"rain":0,"sunrise":"2026-12-24T07:02:00+05:30","sunset":"2026-12-24T18:04:00+05:30"}"""),
            weather["today"],
        )
        assertEquals(
            Json.parseToJsonElement("""[{"date":"2026-12-24","high":29.1,"low":14.2,"rain":0,"text":"Clear","icon":"☀️"},{"date":"2026-12-25","high":28.4,"low":13.9,"text":"Cloudy","icon":"☁️"}]"""),
            weather["days"],
        )
        val hours = weather["hours"] as JsonArray
        assertEquals(24, hours.size)
        assertEquals(Json.parseToJsonElement("""{"time":"2026-12-24T23:00:00+05:30","temp":2.3,"rain":23,"icon":"🌧️"}"""), hours.first())
        val query = requests.last().url
        assertEquals("api.open-meteo.com 18.51957 1.5 auto null", listOf("latitude", "longitude", "timezone", "temperature_unit").joinToString(" ", query.host + " ") { "${query.queryParameter(it)}" })
    }

    @Test fun `imperial units are asked for, and a place is looked up once`() = runTest {
        answerWeather(geo(place("Pune", "India", "IN", "Maharashtra", 18.5)))
        fetch(WeatherSource("Pune", Units.IMPERIAL))
        fetch(WeatherSource(" pune "))
        assertEquals(listOf("geocoding-api.open-meteo.com", "api.open-meteo.com", "api.open-meteo.com"), requests.map { it.url.host })
        assertEquals("fahrenheit mph", requests[1].url.run { queryParameter("temperature_unit") + " " + queryParameter("wind_speed_unit") })
    }

    @Test fun `the country or region decides between places of the same name`() = runTest {
        val portlands = arrayOf(
            place("Portland", "United States", "US", "Oregon", 45.5), place("Portland", "United States", "US", "Maine", 43.6),
            place("Portland", "Australia", "AU", "Victoria", -38.3), place("Portland", "United Kingdom", "GB", "England", 50.5),
        )
        mapOf(
            "Portland" to 45.5, "Portland, Maine" to 43.6, "Portland, ME" to 43.6, "portland , australia" to -38.3,
            "Portland, UK" to 50.5, "Portland, Victoria, Australia" to -38.3, "Portland, OR, USA" to 45.5, "Portland, Nowhere" to 45.5,
        ).forEach { (wish, latitude) ->
            assertEquals(wish, latitude, Weather.place(wish, Json.parseToJsonElement(geo(*portlands)))!!.latitude, 0.0)
        }
        answerWeather("""{"generationtime_ms":0.4}""")
        assertEquals(FetchResult.Failure("There is no place called Xyzzy. Try a town and its country, such as Pune, India"), fetcher.fetch(WeatherSource("Xyzzy")))
        assertEquals("Portland", Weather.placeUrl("Portland, ME").substringAfter("name=").substringBefore('&'))
    }

    @Test fun `a real answer of the place search is understood`() {
        val found = Weather.place("Pune, India", Json.parseToJsonElement(
            """{"results":[{"id":1259229,"name":"Pune","latitude":18.51957,"longitude":73.85535,"elevation":554.0,"feature_code":"PPL","country_code":"IN","admin1_id":1264418,
            "timezone":"Asia/Kolkata","population":3124458,"country_id":1269750,"country":"India","admin1":"Maharashtra","admin2":"Pune","admin3":"Pune City"}],"generationtime_ms":0.088048}""",
        ))
        assertEquals(Weather.Place("Pune", 18.51957, 73.85535), found)
    }

    @Test fun `odd forecasts do not crash`() = runTest {
        listOf("{}", "[]", "3", """{"current":{"time":"x"}}""", """{"current":{"time":"2026-12-24T23:15"},"hourly":{"time":["2026-12-24T23:00"]},"daily":{"time":[]}}""")
            .forEach { assertNull(it, Weather.toJson("P", Json.parseToJsonElement(it))) }
        val bare = """{"current":{"time":"2026-12-24T23:15","weather_code":42},"hourly":{"time":["2026-12-24T23:00"]},"daily":{"time":["2026-12-24"]}}"""
        assertEquals(
            Json.parseToJsonElement("""{"place":"P","now":{},"today":{},"days":[{"date":"2026-12-24"}],"hours":[{"time":"2026-12-24T23:00:00Z"}]}"""),
            Weather.toJson("P", Json.parseToJsonElement(bare)),
        )
        answer = { 429 to """{"error":true,"reason":"Daily API request limit exceeded. Please try again tomorrow."}""" }
        assertEquals(FetchResult.Failure("HTTP 429"), fetcher.fetch(WeatherSource("Pune")))
    }

    @Test fun `samples have the shape of the real thing`() = runTest {
        /** Names of everything inside, so that two documents can be compared without their values. */
        fun shape(node: JsonElement): Any = when (node) {
            is JsonObject -> node.mapValues { shape(it.value) }
            is JsonArray -> listOfNotNull(node.firstOrNull()?.let(::shape))
            is JsonPrimitive -> if (node.isString) "text" else if (node.content in setOf("true", "false")) "flag" else "number"
        }
        answerWeather(geo(place("Pune", "India", "IN", "Maharashtra", 18.5)), forecast(1, 1))
        val sample = WeatherSource("Pune, India").sampleData as JsonObject
        assertEquals(shape(fetch(WeatherSource("Pune"))), shape(sample))
        assertEquals("Pune", (sample["place"] as JsonPrimitive).content)
        assertEquals(24, (sample["hours"] as JsonArray).size)

        val entries = mapOf(LocalDate.now() to 1.0)
        assertEquals(shape(Counters.data(8.0, CounterReset.DAILY, entries, LocalDate.now())), shape(CounterSource("w", 8.0).sampleData!!))
        assertEquals(shape(Counters.data(8.0, CounterReset.DAILY, entries, LocalDate.now())), shape(StepsSource().sampleData!!))
        assertNull((CounterSource("w").sampleData as JsonObject)["goal"])
        assertEquals(1, ((CounterSource("w", resets = CounterReset.NEVER).sampleData as JsonObject)["history"] as JsonArray).size)

        assertNull(RestSource("https://a.example").sampleData)
        assertEquals(JsonPrimitive(1), RestSource("https://a.example", sample = JsonPrimitive(1)).sampleData)
        assertEquals(JsonNull, StaticSource(JsonNull).sampleData)
        listOf(FeedSource("https://a.example"), CalendarSource(), DeviceSource).forEach { assertNotNull(it.sampleData) }
    }
}
