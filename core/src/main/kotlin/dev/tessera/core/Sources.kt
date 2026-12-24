package dev.tessera.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import java.security.MessageDigest

/** Where a widget gets its data from. */
@Serializable
sealed interface Source

/** A source that is downloaded and cached. */
@Serializable
sealed interface NetworkSource : Source {
    val refreshMinutes: Int
}

@Serializable
@SerialName("rest")
data class RestSource(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    override val refreshMinutes: Int = 30,
    /** What a response looks like. Shown in previews only, never on the home screen. */
    val sample: JsonElement? = null,
) : NetworkSource

/** An RSS or Atom feed, read as `{ title, link, items: [{ title, link, date, summary, author }] }`. */
@Serializable
@SerialName("feed")
data class FeedSource(
    val url: String,
    override val refreshMinutes: Int = 60,
) : NetworkSource

/** Open-Meteo, which needs no key. See [Weather] for the shape of the data. */
@Serializable
@SerialName("weather")
data class WeatherSource(
    val place: String,
    val units: Units = Units.METRIC,
    override val refreshMinutes: Int = 60,
) : NetworkSource

@Serializable
enum class Units {
    @SerialName("metric") METRIC,
    @SerialName("imperial") IMPERIAL,
}

/** A number the user changes by tapping, read as `{ value, goal, streak, best, history }`. */
@Serializable
@SerialName("counter")
data class CounterSource(
    val goal: Double? = null,
    val resets: CounterReset = CounterReset.DAILY,
) : Source

@Serializable
enum class CounterReset {
    @SerialName("daily") DAILY,
    @SerialName("weekly") WEEKLY,
    @SerialName("monthly") MONTHLY,
    @SerialName("never") NEVER,
}

/** Steps walked today, from the phone's own sensor. Has the same shape as a daily counter. */
@Serializable
@SerialName("steps")
data class StepsSource(val goal: Double = 8000.0) : Source

/** Upcoming events, read as `{ next, events: [{ title, start, end, allDay, location, calendar }] }`. */
@Serializable
@SerialName("calendar")
data class CalendarSource(val days: Int = 2) : Source

/** Battery and next alarm, read on the device when the widget refreshes. */
@Serializable
@SerialName("device")
data object DeviceSource : Source

/** WorkManager will not run periodic work more often than this. */
const val MIN_REFRESH_MINUTES = 15

/** Identifies a request, so widgets that ask for the same thing share one cached response. */
val NetworkSource.cacheKey: String
    get() = when (this) {
        is RestSource -> sha256(url + "\n" + headers.toSortedMap().entries.joinToString("\n") { "${it.key}:${it.value}" })
        is FeedSource -> sha256("feed\n$url")
        is WeatherSource -> sha256("weather\n${place.trim().lowercase()}\n$units")
    }

private fun sha256(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
