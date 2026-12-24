package dev.tessera.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.round

/**
 * Turns Open-Meteo's arrays into names that are easy to bind to:
 * `{ place, now: { temp, feels, humidity, wind, text, icon, sky, night }, today: { high, low, rain, sunrise, sunset },
 * days: [{ date, high, low, rain, text, icon, sky }], hours: [{ time, temp, rain, icon, sky }] }`.
 */
object Weather {
    private const val PLACES = "geocoding-api.open-meteo.com"
    private const val FORECAST = "api.open-meteo.com"
    internal val HOSTS = setOf(PLACES, FORECAST)
    private const val HOURS = 24

    internal data class Place(val name: String, val latitude: Double, val longitude: Double)

    /** The search knows names only, so what follows a comma is used afterwards, to choose between the results. */
    internal fun placeUrl(place: String): String = HttpUrl.Builder().scheme("https").host(PLACES).addPathSegments("v1/search")
        .addQueryParameter("name", place.substringBefore(',').trim())
        .addQueryParameter("count", "10")
        .build().toString()

    internal fun place(wish: String, response: JsonElement): Place? {
        val regions = wish.split(',').drop(1).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val best = response["results"].objects().maxByOrNull { result -> regions.sumOf { result.fit(it) } } ?: return null
        return Place(
            name = best["name"].text ?: return null,
            latitude = best["latitude"].number ?: return null,
            longitude = best["longitude"].number ?: return null,
        )
    }

    /** 2 for the name or code of the country or region, 1 for a likely abbreviation such as TX, UK or USA. */
    private fun JsonObject.fit(region: String): Int =
        listOf("country", "country_code", "admin1", "admin2", "admin3").mapNotNull { this[it].text?.lowercase() }.maxOfOrNull { name ->
            when {
                name == region -> 2
                region.length in 2..3 && name.first() == region.first() && region.isWithin(name) -> 1
                else -> 0
            }
        } ?: 0

    /** Whether these letters appear in [name] in the same order. */
    private fun String.isWithin(name: String): Boolean {
        var from = 0
        return all { letter -> name.indexOf(letter, from).also { from = it + 1 } >= 0 }
    }

    internal fun forecastUrl(place: Place, units: Units): String = HttpUrl.Builder().scheme("https").host(FORECAST).addPathSegments("v1/forecast")
        .addQueryParameter("latitude", place.latitude.toString())
        .addQueryParameter("longitude", place.longitude.toString())
        .addQueryParameter("current", "temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,weather_code,is_day")
        .addQueryParameter("hourly", "temperature_2m,precipitation_probability,weather_code,is_day")
        .addQueryParameter("daily", "temperature_2m_max,temperature_2m_min,precipitation_probability_max,weather_code,sunrise,sunset")
        .addQueryParameter("timezone", "auto")
        .apply {
            if (units == Units.IMPERIAL) {
                addQueryParameter("temperature_unit", "fahrenheit")
                addQueryParameter("wind_speed_unit", "mph")
            }
        }
        .build().toString()

    internal fun toJson(place: String, forecast: JsonElement): JsonObject? {
        val current = forecast["current"] as? JsonObject ?: return null
        val now = current["time"].time ?: return null
        val offset = ZoneOffset.ofTotalSeconds(forecast["utc_offset_seconds"].number?.toInt()?.takeIf { it in -64_800..64_800 } ?: 0)
        fun JsonElement?.iso() = JsonPrimitive(time?.atOffset(offset)?.toIso())

        val days = forecast["daily"].rows()
        // The hour that is going on now counts too, and in some time zones hours do not start at :00.
        val hours = forecast["hourly"].rows().dropWhile { hour -> hour["time"].time?.let { it <= now.minusHours(1) } ?: true }.take(HOURS)
        if (days.isEmpty() || hours.isEmpty()) return null

        return buildJsonObject {
            put("place", place)
            putJsonObject("now") {
                val sky = Sky.of(current)
                value("temp", current["temperature_2m"])
                value("feels", current["apparent_temperature"])
                value("humidity", current["relative_humidity_2m"])
                value("wind", current["wind_speed_10m"])
                value("text", sky.text)
                value("icon", sky.icon)
                value("sky", sky.kind)
                put("night", sky.isNight)
            }
            putJsonObject("today") {
                val today = days.first()
                value("high", today["temperature_2m_max"])
                value("low", today["temperature_2m_min"])
                value("rain", today["precipitation_probability_max"])
                value("sunrise", today["sunrise"].iso())
                value("sunset", today["sunset"].iso())
            }
            putJsonArray("days") {
                days.forEach { day ->
                    val sky = Sky.of(day)
                    add(buildJsonObject {
                        value("date", day["time"])
                        value("high", day["temperature_2m_max"])
                        value("low", day["temperature_2m_min"])
                        value("rain", day["precipitation_probability_max"])
                        value("text", sky.text)
                        value("icon", sky.icon)
                        value("sky", sky.kind)
                    })
                }
            }
            putJsonArray("hours") {
                hours.forEach { hour ->
                    add(buildJsonObject {
                        value("time", hour["time"].iso())
                        value("temp", hour["temperature_2m"])
                        value("rain", hour["precipitation_probability"])
                        value("icon", Sky.of(hour).icon)
                        value("sky", Sky.of(hour).kind)
                    })
                }
            }
        }
    }

    /** An invented day, passed through [toJson] so that it cannot differ in shape from the real thing. */
    internal fun sample(place: String, units: Units, today: LocalDate): JsonObject? {
        fun temp(celsius: Double) = if (units == Units.METRIC) celsius else round(celsius * 18 + 320) / 10.0
        fun wind(kmh: Double) = if (units == Units.METRIC) kmh else round(kmh * 6.2) / 10.0
        val codes = listOf(1, 2, 3, 61, 80, 2, 0)
        val forecast = buildJsonObject {
            putJsonObject("current") {
                put("time", "${today}T09:00")
                put("temperature_2m", temp(21.4))
                put("apparent_temperature", temp(22.0))
                put("relative_humidity_2m", 58)
                put("wind_speed_10m", wind(9.7))
                put("weather_code", 1)
                put("is_day", 1)
            }
            putJsonObject("hourly") {
                val start = today.atStartOfDay()
                val hours = 0..47
                putJsonArray("time") { hours.forEach { add(start.plusHours(it.toLong()).toString()) } }
                putJsonArray("temperature_2m") { hours.forEach { add(temp(round(200 - 60 * cos((it - 3) * PI / 12)) / 10.0)) } }
                putJsonArray("precipitation_probability") { hours.forEach { add(if (it % 24 in 15..19) 40 else 5) } }
                putJsonArray("weather_code") { hours.forEach { add(if (it % 24 in 15..19) 61 else 1) } }
                putJsonArray("is_day") { hours.forEach { add(if (it % 24 in 7..18) 1 else 0) } }
            }
            putJsonObject("daily") {
                putJsonArray("time") { codes.indices.forEach { add(today.plusDays(it.toLong()).toString()) } }
                putJsonArray("temperature_2m_max") { listOf(26.0, 27.1, 25.3, 23.8, 24.4, 26.2, 27.5).forEach { add(temp(it)) } }
                putJsonArray("temperature_2m_min") { listOf(14.0, 14.6, 15.2, 13.9, 13.1, 13.4, 14.2).forEach { add(temp(it)) } }
                putJsonArray("precipitation_probability_max") { listOf(40, 10, 20, 75, 55, 10, 0).forEach { add(it) } }
                putJsonArray("weather_code") { codes.forEach { add(it) } }
                putJsonArray("sunrise") { codes.indices.forEach { add("${today.plusDays(it.toLong())}T06:42") } }
                putJsonArray("sunset") { codes.indices.forEach { add("${today.plusDays(it.toLong())}T18:08") } }
            }
            put("utc_offset_seconds", ZoneId.systemDefault().rules.getOffset(today.atTime(9, 0)).totalSeconds)
        }
        return toJson(place, forecast)
    }

    private class Sky(val text: JsonPrimitive, val icon: JsonPrimitive, val kind: JsonPrimitive, val isNight: Boolean) {
        companion object {
            /** A day has no `is_day`, and is described as it is by daylight. */
            fun of(row: Map<String, JsonElement>): Sky {
                val isNight = row["is_day"].number == 0.0
                val (text, icon) = describe((row["weather_code"] as? JsonPrimitive)?.intOrNull, isNight) ?: (null to null)
                return Sky(JsonPrimitive(text), JsonPrimitive(icon), JsonPrimitive(kind((row["weather_code"] as? JsonPrimitive)?.intOrNull)), isNight)
            }

            /** One word for what to draw. */
            private fun kind(code: Int?): String? = when (code) {
                0, 1 -> "clear"
                2 -> "partly"
                3 -> "cloudy"
                45, 48 -> "fog"
                51, 53, 55, 56, 57 -> "drizzle"
                61, 63, 65, 66, 67, 80, 81, 82 -> "rain"
                71, 73, 75, 77, 85, 86 -> "snow"
                95, 96, 99 -> "storm"
                else -> null
            }

            /** The WMO codes that Open-Meteo uses. */
            private fun describe(code: Int?, isNight: Boolean): Pair<String, String>? = when (code) {
                0 -> "Clear" to if (isNight) "🌙" else "☀️"
                1 -> "Mostly clear" to if (isNight) "🌙" else "🌤️"
                2 -> "Partly cloudy" to if (isNight) "☁️" else "⛅"
                3 -> "Cloudy" to "☁️"
                45, 48 -> "Fog" to "🌫️"
                51, 53, 55 -> "Drizzle" to "🌦️"
                56, 57 -> "Freezing drizzle" to "🌧️"
                61 -> "Light rain" to "🌧️"
                63 -> "Rain" to "🌧️"
                65 -> "Heavy rain" to "🌧️"
                66, 67 -> "Freezing rain" to "🌧️"
                71 -> "Light snow" to "🌨️"
                73, 77 -> "Snow" to "🌨️"
                75 -> "Heavy snow" to "❄️"
                80 -> "Light showers" to "🌦️"
                81 -> "Showers" to "🌧️"
                82 -> "Heavy showers" to "🌧️"
                85, 86 -> "Snow showers" to "🌨️"
                95 -> "Thunderstorm" to "⛈️"
                96, 99 -> "Hail storm" to "⛈️"
                else -> null
            }
        }
    }

    /** `{ "time": […], "temp": […] }` as a list of `{ time, temp }`. */
    private fun JsonElement?.rows(): List<Map<String, JsonElement>> {
        val columns = (this as? JsonObject)?.mapNotNull { (name, values) -> (values as? JsonArray)?.let { name to it } }?.toMap().orEmpty()
        val size = columns["time"]?.size ?: 0
        return List(size) { i -> columns.mapNotNull { (name, values) -> values.getOrNull(i)?.let { name to it } }.toMap() }
    }

    private fun JsonObjectBuilder.value(name: String, value: JsonElement?) {
        if (value != null && value !is JsonNull) put(name, value)
    }

    private operator fun JsonElement?.get(name: String): JsonElement? = (this as? JsonObject)?.get(name)
    private fun JsonElement?.objects(): List<JsonObject> = (this as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
    private val JsonElement?.text: String? get() = (this as? JsonPrimitive)?.contentOrNull
    private val JsonElement?.number: Double? get() = (this as? JsonPrimitive)?.doubleOrNull
    private val JsonElement?.time: LocalDateTime? get() = text?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
}
