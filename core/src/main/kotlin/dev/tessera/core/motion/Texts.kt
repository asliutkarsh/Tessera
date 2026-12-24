package dev.tessera.core.motion

import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/** Numbers and dates as text. */
internal class Texts(private val locale: Locale, private val zone: ZoneId, private val hours24: Boolean) {
    fun number(value: Double, pattern: String?): String =
        DecimalFormat(pattern ?: "0.##", DecimalFormatSymbols.getInstance(locale)).apply { roundingMode = RoundingMode.HALF_UP }.format(value)
            // Rounding a small negative number leaves the sign behind.
            .let { if (it.startsWith("-") && it.none { char -> char in '1'..'9' }) it.drop(1) else it }

    fun date(value: Value, pattern: String): String = time(value)?.let { format(it, pattern) } ?: MISSING

    fun format(time: ZonedDateTime, pattern: String): String = try {
        DateTimeFormatter.ofPattern(if (pattern == "time") (if (hours24) "HH:mm" else "h:mm a") else pattern, locale).format(time)
    } catch (_: IllegalArgumentException) {
        throw FormulaException("\"$pattern\" is not a date pattern. Use one such as \"EEE d MMM\" or \"HH:mm\"")
    }

    /** Reads ISO dates and times, and numbers since 1970 in seconds or milliseconds. */
    fun time(value: Value): ZonedDateTime? = when (value) {
        is Value.Num -> Instant.ofEpochMilli(if (value.value < 1e11) (value.value * 1000).toLong() else value.value.toLong()).atZone(zone)
        is Value.Text -> read(value.value.trim())
        else -> null
    }

    private fun read(text: String): ZonedDateTime? {
        val readers = listOf<(String) -> ZonedDateTime>(
            { OffsetDateTime.parse(it).atZoneSameInstant(zone) },
            { LocalDateTime.parse(it).atZone(zone) },
            { LocalDate.parse(it).atStartOfDay(zone) },
        )
        return readers.firstNotNullOfOrNull { read ->
            try {
                read(text)
            } catch (_: DateTimeParseException) {
                null
            }
        }
    }

    companion object {
        /** Shown for something that has not arrived yet. */
        const val MISSING = "–"

        /** Whether a pattern after `|` is one for dates. Patterns for numbers have no letters. */
        fun isDate(pattern: String) = pattern.any { it.isLetter() }
    }
}
