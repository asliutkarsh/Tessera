package dev.tessera.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToLong

/** Downloads any [NetworkSource]. A success is always JSON, whatever the server sent. */
class SourceFetcher(private val rest: RestFetcher) {
    /** Towns do not move, so each is looked up once. */
    private val places = ConcurrentHashMap<String, Weather.Place>()

    suspend fun fetch(source: NetworkSource): FetchResult = when (source) {
        is RestSource -> rest.fetchJson(source)
        is FeedSource -> feed(source)
        is WeatherSource -> weather(source)
    }

    private suspend fun feed(source: FeedSource): FetchResult {
        val result = rest.fetch(source.url, mapOf("Accept" to FEED_TYPES), RestFetcher.MAX_FEED_BYTES)
        if (result !is FetchResult.Success) return result
        val feed = Feed.toJson(result.body) ?: return FetchResult.Failure("There is no RSS or Atom feed at this address")
        return success(feed)
    }

    private suspend fun weather(source: WeatherSource): FetchResult {
        val key = source.place.trim().lowercase()
        val place = places[key] ?: run {
            val result = rest.fetchJson(RestSource(Weather.placeUrl(source.place)))
            if (result !is FetchResult.Success) return result
            Weather.place(source.place, parse(result))
                ?: return FetchResult.Failure("There is no place called ${source.place.trim()}. Try a town and its country, such as Pune, India")
        }
        places[key] = place
        val result = rest.fetchJson(RestSource(Weather.forecastUrl(place, source.units)))
        if (result !is FetchResult.Success) return result
        val weather = Weather.toJson(place.name, parse(result)) ?: return FetchResult.Failure("The weather service sent something unexpected")
        return success(weather)
    }

    private fun parse(result: FetchResult.Success) = Json.parseToJsonElement(result.body.decodeToString())

    /** A feed can have addresses of any length in it, and what is kept has the same limit as any other response. */
    private fun success(data: JsonObject): FetchResult {
        val body = data.toString().toByteArray()
        return if (body.size > RestFetcher.MAX_JSON_BYTES) FetchResult.Failure("The response is over ${RestFetcher.MAX_JSON_BYTES / 1024} KB")
        else FetchResult.Success(body)
    }

    private companion object {
        const val FEED_TYPES = "application/rss+xml, application/atom+xml, application/xml;q=0.9, text/xml;q=0.9, */*;q=0.5"
    }
}

/** With seconds, which the `toString` of these classes leaves out when they are zero. */
internal fun OffsetDateTime.toIso(): String = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(this)

/**
 * What a source looks like before it has any data, for previews. Made up.
 * Null only for a `rest` source without a sample.
 */
val Source.sampleData: JsonElement?
    get() {
        val today = LocalDate.now()
        fun at(day: LocalDate, hour: Int, minute: Int = 0) = day.atTime(hour, minute).atZone(ZoneId.systemDefault()).toOffsetDateTime()
        return when (this) {
            is RestSource -> sample
            is CounterSource -> {
                val target = goal ?: if (resets == CounterReset.NEVER) 20.0 else 3.0
                fun share(of: Double) = (target * of).let { if (target >= 1) it.roundToLong().toDouble() else it }
                // Newest first, one entry in each period up to now.
                val counts = sequenceOf(0.6, 1.0, 1.0, 1.2, 1.0, 0.7, 1.0, 0.4).map(::share)
                val periods = generateSequence(Counters.period(resets, today)) { period ->
                    Counters.period(resets, period.minusDays(1)).takeIf { it < period }
                }
                Counters.data(goal, resets, periods.zip(sample?.let { sequenceOf(it) + counts.drop(1) } ?: counts).toMap(), today)
            }
            is StepsSource -> {
                val counts = sequenceOf(5268.0, 8054.0, 10372.0, 7431.0, 9120.0, 8815.0, 6240.0)
                Counters.data(goal, CounterReset.DAILY, generateSequence(today) { it.minusDays(1) }.zip(counts).toMap(), today)
            }
            is FeedSource -> buildJsonObject {
                put("title", "Example news")
                put("link", "https://example.com/")
                putJsonArray("items") {
                    listOf("A quiet week for the weather", "Library opens on Sundays", "New train line starts in spring", "How to grow tomatoes on a balcony")
                        .forEachIndexed { i, title ->
                            add(buildJsonObject {
                                put("title", title)
                                put("link", "https://example.com/${i + 1}")
                                put("date", at(today.minusDays(i.toLong()), 8, 30).toIso())
                                put("summary", "The first lines of the article, as plain text.")
                                put("author", if (i % 2 == 0) "Ada Example" else "Sam Example")
                            })
                        }
                }
            }
            is WeatherSource -> Weather.sample(place.substringBefore(',').trim(), units, today)
            is CalendarSource -> {
                fun event(title: String, start: OffsetDateTime, minutes: Long, location: String?, calendar: String) = buildJsonObject {
                    put("title", title)
                    put("start", start.toIso())
                    put("end", start.plusMinutes(minutes).toIso())
                    put("allDay", minutes >= 24 * 60)
                    location?.let { put("location", it) }
                    put("calendar", calendar)
                }
                // Always still to come, whatever the time is.
                val soon = OffsetDateTime.now().truncatedTo(ChronoUnit.HOURS).plusMinutes(if (OffsetDateTime.now().minute < 25) 60 else 90)
                val events = listOf(
                    event("Lunch with Sam", soon, 60, "Corner Cafe", "Personal"),
                    event("Team call", soon.plusMinutes(150), 30, null, "Work"),
                    event("Dentist", at(today.plusDays(1), 15, 15), 45, "12 High Street", "Personal"),
                ).filterIndexed { i, _ -> i == 0 || days > 1 || i == 1 && soon.plusMinutes(150).toLocalDate() == today }
                buildJsonObject {
                    put("next", events.first())
                    put("events", buildJsonArray { events.forEach(::add) })
                }
            }
            DeviceSource -> buildJsonObject {
                putJsonObject("battery") {
                    put("level", 81)
                    put("charging", false)
                    put("temperature", 31)
                }
                putJsonObject("alarm") { put("next", at(today.plusDays(1), 7).toInstant().toEpochMilli()) }
                putJsonObject("storage") {
                    put("used", 86)
                    put("free", 42)
                    put("total", 128)
                }
                putJsonObject("memory") {
                    put("used", 5.1)
                    put("free", 2.9)
                    put("total", 8)
                }
                put("network", "wifi")
                put("ringer", "ring")
                put("volume", 60)
                put("playing", true)
                put("torch", false)
                put("model", "Pixel 10")
                put("android", "16")
            }
            MusicSource -> buildJsonObject {
                val passed = 83
                put("title", "Paper Lanterns")
                put("artist", "The Night Ferries")
                put("album", "Harbour Lights")
                put("app", "Music")
                put("cover", "sample:cover1")
                put("playing", true)
                put("passed", passed)
                put("total", 222)
                put("left", 222 - passed)
                put("start", System.currentTimeMillis() - passed * 1000L)
                put("end", System.currentTimeMillis() + (222 - passed) * 1000L)
            }
            is SleepSource -> buildJsonObject {
                val stages = listOf("light" to 0.5, "deep" to 0.9, "light" to 0.8, "rem" to 0.4, "light" to 1.1, "deep" to 0.6, "awake" to 0.2, "light" to 1.0, "rem" to 0.9, "light" to 0.6, "rem" to 0.6)
                val night = stages.sumOf { it.second }
                put("value", 7.4)
                put("goal", goal)
                putJsonArray("history") { listOf(6.8, 7.9, 7.1, 5.6, 8.2, 7.7, 7.4).forEach { add(it) } }
                put("start", at(today.minusDays(1), 23, 12).toIso())
                put("end", at(today.minusDays(1), 23, 12).plusSeconds((night * 3600).toLong()).toIso())
                stages.groupBy({ it.first }, { it.second }).forEach { (stage, hours) -> put(stage, (hours.sum() * 10).roundToLong() / 10.0) }
                putJsonArray("stages") {
                    stages.fold(0.0) { from, (stage, hours) ->
                        val to = from + hours / night
                        add(buildJsonObject { put("stage", stage); put("from", from); put("to", to) })
                        to
                    }
                }
            }
            HeartSource -> buildJsonObject {
                put("value", 72)
                put("time", OffsetDateTime.now().minusMinutes(4).toIso())
                put("low", 54)
                put("high", 128)
                put("average", 71)
                put("resting", 58)
                putJsonArray("hours") {
                    val averages = listOf(58, 56, 55, 57, 60, 66, 78, 92, 81, 74, 72, 76, 84, 79, 73, 70, 75, 112, 96, 82, 76, 71, 68, 72)
                    averages.forEachIndexed { i, average ->
                        add(buildJsonObject {
                            put("time", OffsetDateTime.now().truncatedTo(ChronoUnit.HOURS).minusHours(23L - i).toIso())
                            put("low", average - 6 - i % 4)
                            put("high", average + 9 + i % 5 * 3)
                            put("average", average)
                        })
                    }
                }
            }
            is WorkoutsSource -> buildJsonObject {
                put("value", 118)
                put("goal", goal)
                putJsonArray("history") { listOf(0, 45, 0, 28, 0, 52, 38).forEach { add(it) } }
                put("count", 3)
                putJsonArray("items") {
                    fun workout(title: String, icon: String, days: Long, hour: Int, minutes: Long, distance: Double?, calories: Int) = add(buildJsonObject {
                        put("title", title)
                        put("icon", icon)
                        put("start", at(today.minusDays(days), hour, 10).toIso())
                        put("end", at(today.minusDays(days), hour, 10).plusMinutes(minutes).toIso())
                        put("minutes", minutes)
                        distance?.let { put("distance", it) }
                        put("calories", calories)
                    })
                    workout("Running", "run", 0, 7, 38, 6.2, 412)
                    workout("Strength", "weight", 1, 18, 52, null, 318)
                    workout("Cycling", "bike", 3, 17, 28, 9.4, 236)
                    workout("Yoga", "yoga", 5, 8, 45, null, 142)
                }
            }
            is OwnSource -> Own.data(this, Own.sample(this, today), java.time.ZonedDateTime.now())
        }
    }
