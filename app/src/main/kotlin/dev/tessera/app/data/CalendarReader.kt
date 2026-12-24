package dev.tessera.app.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Instances
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** The phone cannot provide this, and trying again will not help. [message] says what will. */
class UnavailableException(override val message: String) : Exception(message)

/** The `calendar` source: what is left of today, and the days after it. */
class CalendarReader(private val context: Context) {

    private class Event(
        val title: String?,
        val start: ZonedDateTime,
        val end: ZonedDateTime,
        val allDay: Boolean,
        val location: String?,
        val calendar: String?,
    ) {
        fun toJson() = buildJsonObject {
            title?.let { put("title", it) }
            put("start", DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(start))
            put("end", DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(end))
            put("allDay", allDay)
            location?.let { put("location", it) }
            calendar?.let { put("calendar", it) }
        }
    }

    fun read(days: Int, now: ZonedDateTime): JsonObject {
        if (!context.isAllowed(Manifest.permission.READ_CALENDAR)) throw UnavailableException("Allow calendar access in the app")
        val until = now.toLocalDate().plusDays(days.toLong()).atStartOfDay(now.zone)
        val uri = Instances.CONTENT_URI.buildUpon().also {
            // All-day events are stored in UTC, up to a day away from where they belong.
            ContentUris.appendId(it, now.minusDays(1).toInstant().toEpochMilli())
            ContentUris.appendId(it, until.plusDays(1).toInstant().toEpochMilli())
        }.build()
        val found = context.contentResolver.query(uri, COLUMNS, WANTED, null, Instances.BEGIN)?.use { cursor ->
            buildList<Event> { while (cursor.moveToNext()) add(cursor.event(now.zone)) }
        } ?: throw UnavailableException("The calendar on this phone could not be read")
        val events = found.filter { it.end > now && it.start < until }.sortedBy { it.start.toInstant() }
        // A meeting that is already going on is only the next one if none follows, and a holiday never is.
        val meetings = events.filterNot { it.allDay }
        val next = meetings.find { it.start > now } ?: meetings.firstOrNull()
        return buildJsonObject {
            next?.let { put("next", it.toJson()) }
            putJsonArray("events") { events.take(MAX_EVENTS).forEach { add(it.toJson()) } }
        }
    }

    private fun Cursor.event(zone: ZoneId): Event {
        val allDay = getInt(3) != 0
        fun time(column: Int): ZonedDateTime {
            val instant = Instant.ofEpochMilli(getLong(column))
            return if (allDay) instant.atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone) else instant.atZone(zone)
        }
        fun text(column: Int): String? = getString(column)?.trim()?.ifEmpty { null }
        return Event(text(0), time(1), time(2), allDay, text(4), text(5))
    }

    private companion object {
        const val MAX_EVENTS = 20
        val COLUMNS = arrayOf(
            Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY, Instances.EVENT_LOCATION, Instances.CALENDAR_DISPLAY_NAME,
        )
        const val WANTED = "${Instances.VISIBLE} = 1" +
            " AND (${Instances.SELF_ATTENDEE_STATUS} IS NULL OR ${Instances.SELF_ATTENDEE_STATUS} != ${Attendees.ATTENDEE_STATUS_DECLINED})" +
            " AND (${Instances.STATUS} IS NULL OR ${Instances.STATUS} != ${Instances.STATUS_CANCELED})"
    }
}
