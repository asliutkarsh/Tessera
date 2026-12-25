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
    /** What an example of the widget shows, where most numbers would make no sense, such as in a game. */
    val sample: Double? = null,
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

/**
 * What is playing now, from whichever app plays it. Read as `{ title, artist, album, app, cover, playing, passed, total }`, in seconds.
 * While it plays there are also `start` and `end`, in milliseconds as if at normal speed, and `speed` if that is another one.
 * There is no title while nothing plays. An add-on reads it, because it takes a permission that few people want to give.
 */
@Serializable
@SerialName("music")
data object MusicSource : Source

/** What a watch, a ring or an app has written into Health Connect. What nobody measured is not there. */
@Serializable
sealed interface HealthSource : Source

/**
 * The last night, in hours. Has the shape of a daily counter without a streak, and
 * `{ start, end, deep, rem, light, awake, stages: [{ stage, from, to }] }`, where a stage runs from 0 to 1 of the night.
 */
@Serializable
@SerialName("sleep")
data class SleepSource(val goal: Double = 8.0) : HealthSource

/** Beats per minute, read as `{ value, time, low, high, average, resting, hours: [{ time, low, high, average }] }`. All but the first two are about today. */
@Serializable
@SerialName("heart")
data object HeartSource : HealthSource

/**
 * Sport, in minutes. `value` and `goal` are about the week, `history` has the last 7 days, and with it come
 * `{ count, items: [{ title, icon, start, end, minutes, distance, calories }] }`, the last one first.
 */
@Serializable
@SerialName("workouts")
data class WorkoutsSource(val goal: Double = 150.0) : HealthSource

/** Something that belongs to one widget, because the person says it there or sets it going. See [Own] for the shape of the data. */
@Serializable
sealed interface OwnSource : Source

/** Something only the person knows. It is asked for when the widget is added, and again by the tap `edit:name`. */
@Serializable
sealed interface AskedSource : OwnSource {
    /** The question, such as "When is your trip?". */
    val label: String?
}

/** A few words, such as a name or a note, read as `{ value }`. */
@Serializable
@SerialName("text")
data class TextSource(override val label: String? = null, val sample: String? = null) : AskedSource

/** Lines that can be ticked off, read as `{ items: [{ text, done }], count, done, left }`. */
@Serializable
@SerialName("list")
data class ListSource(override val label: String? = null, val sample: List<String> = emptyList()) : AskedSource

/** A day, read as `{ value, days, next, nextDays, years }`. */
@Serializable
@SerialName("date")
data class DateSource(override val label: String? = null, val sample: String? = null) : AskedSource

/** Pictures from the phone, read as `{ items, count }`. */
@Serializable
@SerialName("photos")
data class PhotosSource(override val label: String? = null, val count: Int = 1) : AskedSource

/** Apps that the widget opens, read as `{ items: [{ name, icon, glyph }], count }`. */
@Serializable
@SerialName("apps")
data class AppsSource(override val label: String? = null, val count: Int = 4) : AskedSource

/** People to call or write to, read as `{ items: [{ name, initials }], count }`. */
@Serializable
@SerialName("contacts")
data class ContactsSource(override val label: String? = null, val count: Int = 1) : AskedSource

/** Counts down from so many [minutes], or up if there are none. Read as `{ running, left, passed, total, end, done, rounds }`. */
@Serializable
@SerialName("timer")
data class TimerSource(val minutes: Double? = null) : OwnSource {
    val seconds: Double? get() = minutes?.takeIf { it.isFinite() }?.coerceIn(1.0 / 60, 24 * 60.0)?.times(60)
}

/** The battery, the next alarm, storage, sound and the like, read on the device when the widget refreshes. */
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
