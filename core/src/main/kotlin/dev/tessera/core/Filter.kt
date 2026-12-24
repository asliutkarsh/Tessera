package dev.tessera.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Currency
import java.util.Locale

/** The device settings that decide how values are written out. */
data class FormatContext(val locale: Locale, val zone: ZoneId, val now: Long)

/**
 * A step in a binding. Filters map a list of nodes to a list of nodes, so an input a filter cannot
 * read becomes an empty list, which is shown as a dash.
 */
internal class Filter(
    /** Returns why the argument is unusable, or null. Runs at validation time. */
    val check: (arg: String?) -> String?,
    val apply: (List<JsonElement>, arg: String?, FormatContext) -> List<JsonElement>,
) {
    companion object {
        val byName: Map<String, Filter> = linkedMapOf(
            "number" to number { value, arg, format -> format.decimal(value, arg?.toInt()) },
            "signed" to number { value, arg, format ->
                (if (value.signum() > 0) "+" else "") + format.decimal(value, arg?.toInt() ?: 2)
            },
            "percent" to number { value, arg, format -> format.decimal(value, arg?.toInt() ?: 0) + "%" },
            "compact" to number { value, arg, format -> format.compact(value, arg?.toInt() ?: 1) },
            "currency" to Filter(::checkCurrency) { nodes, arg, format ->
                nodes.mapNumbers { JsonPrimitive(format.currency(it, arg!!)) }
            },
            "mul" to Filter({ if (it?.toNumber() == null) "needs a number, such as mul:100" else null }) { nodes, arg, _ ->
                nodes.mapNumbers { it.multiply(arg!!.toNumber(), PRECISION).toNode() }
            },
            "sum" to Filter(::noArgument) { nodes, _, _ ->
                val numbers = nodes.flattenArrays().mapNotNull { it.toNumber() }
                if (numbers.isEmpty()) emptyList() else listOf(numbers.reduce { a, b -> a.add(b, PRECISION) }.toNode())
            },
            "count" to Filter(::noArgument) { nodes, _, _ ->
                listOf(JsonPrimitive(nodes.flattenArrays().size))
            },
            "upper" to text { value, _, format -> value.uppercase(format.locale) },
            "lower" to text { value, _, format -> value.lowercase(format.locale) },
            "line" to text { value, _, _ -> value.lineSequence().first() },
            "truncate" to Filter({ if ((it?.toIntOrNull() ?: 0) < 1) "needs a length, such as truncate:20" else null }) { nodes, arg, _ ->
                val length = arg!!.toInt()
                nodes.map { node ->
                    val value = node.toDisplayText()
                    JsonPrimitive(if (value.length <= length) value else value.take(length - 1).trimEnd() + "…")
                }
            },
            "date" to Filter(::checkDatePattern) { nodes, arg, format ->
                nodes.mapNotNull { node ->
                    val time = node.toTime(format.zone) ?: return@mapNotNull null
                    JsonPrimitive(DateTimeFormatter.ofPattern(arg!!, format.locale).format(time))
                }
            },
            "ago" to Filter(::noArgument) { nodes, _, format ->
                nodes.mapNotNull { node ->
                    val time = node.toTime(format.zone) ?: return@mapNotNull null
                    JsonPrimitive(ago(format.now - time.toInstant().toEpochMilli()))
                }
            },
            "default" to Filter({ if (it == null) "needs a value, such as default:0" else null }) { nodes, arg, _ ->
                nodes.ifEmpty { listOf(JsonPrimitive(arg!!)) }
            },
        )

        private fun number(format: (BigDecimal, String?, FormatContext) -> String) = Filter(
            check = { arg -> if (arg != null && arg.toIntOrNull() !in 0..10) "takes 0 to 10 decimals" else null },
            apply = { nodes, arg, context -> nodes.mapNumbers { JsonPrimitive(format(it, arg, context)) } },
        )

        private fun text(transform: (String, String?, FormatContext) -> String) = Filter(::noArgument) { nodes, arg, context ->
            nodes.map { JsonPrimitive(transform(it.toDisplayText(), arg, context)) }
        }

        private fun noArgument(arg: String?) = if (arg != null) "takes no argument" else null

        private fun checkCurrency(arg: String?) =
            if (arg != null && runCatching { Currency.getInstance(arg) }.isSuccess) null
            else "needs an ISO code, such as currency:USD"

        private fun checkDatePattern(arg: String?): String? {
            if (arg.isNullOrBlank()) return "needs a pattern, such as date:HH:mm"
            // Formatting a full timestamp also catches letters that parse but cannot be printed.
            return runCatching { DateTimeFormatter.ofPattern(arg, Locale.ROOT).format(ZonedDateTime.now()) }
                .exceptionOrNull()?.let { "\"$arg\" is not a date pattern" }
        }
    }
}

private fun List<JsonElement>.flattenArrays() = flatMap { if (it is JsonArray) it else listOf(it) }

private fun List<JsonElement>.mapNumbers(transform: (BigDecimal) -> JsonElement) =
    mapNotNull { node -> node.toNumber()?.let(transform) }

/** Without a limit, multiplying a value by itself a few times would give it millions of digits. */
internal val PRECISION: MathContext = MathContext.DECIMAL128

/** More than any real quantity needs. Writing out a value such as 1e999999999 would take a gigabyte. */
private const val MAX_EXPONENT = 100
private const val MAX_NUMBER_LENGTH = 1_000

/** Plain digits: BigDecimal would otherwise print some values as 1E+3. A result that is out of range is missing. */
internal fun BigDecimal.toNode(): JsonPrimitive = inRange()?.let { JsonPrimitive(it.stripTrailingZeros().toPlainString()) } ?: JsonNull

/** Many APIs send numbers as strings, so both are accepted. */
internal fun JsonElement.toNumber(): BigDecimal? = (this as? JsonPrimitive)?.content?.toNumber()

internal fun String.toNumber(): BigDecimal? =
    trim().takeIf { it.length <= MAX_NUMBER_LENGTH }?.toBigDecimalOrNull()?.inRange()

private fun BigDecimal.inRange(): BigDecimal? {
    val exponent = precision().toLong() - scale()
    return when {
        signum() == 0 || exponent < -MAX_EXPONENT -> BigDecimal.ZERO
        exponent > MAX_EXPONENT -> null
        else -> this
    }
}

private fun FormatContext.decimal(value: BigDecimal, decimals: Int?): String =
    NumberFormat.getNumberInstance(locale).apply {
        roundingMode = RoundingMode.HALF_UP
        maximumFractionDigits = decimals ?: 2
        minimumFractionDigits = decimals ?: 0
    }.format(value)

private fun FormatContext.currency(value: BigDecimal, code: String): String {
    val currency = Currency.getInstance(code)
    return NumberFormat.getCurrencyInstance(locale).apply {
        this.currency = currency
        roundingMode = RoundingMode.HALF_UP
        // Whole units are enough at a glance once the value is large.
        val digits = if (value.abs() >= BigDecimal(10_000)) 0 else currency.defaultFractionDigits.coerceAtLeast(0)
        minimumFractionDigits = digits
        maximumFractionDigits = digits
    }.format(value)
}

private fun FormatContext.compact(value: BigDecimal, decimals: Int): String {
    val units = listOf("" to 1L, "K" to 1_000L, "M" to 1_000_000L, "B" to 1_000_000_000L, "T" to 1_000_000_000_000L)
    var index = units.indexOfLast { value.abs() >= BigDecimal(it.second) }.coerceAtLeast(0)
    fun scaled() = value.divide(BigDecimal(units[index].second), decimals, RoundingMode.HALF_UP)
    // 999,950 rounds to 1000.0K, which should read 1M.
    if (scaled().abs() >= BigDecimal(1_000) && index < units.lastIndex) index++
    val number = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = decimals }
    return number.format(scaled()) + units[index].first
}

private fun ago(millis: Long): String {
    val minutes = millis / 60_000
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "${minutes}m ago"
        minutes < 48 * 60 -> "${minutes / 60}h ago"
        else -> "${minutes / (24 * 60)}d ago"
    }
}

/** Tens of thousands of years, which every kind of date can still hold. */
private val MAX_EPOCH = BigDecimal(1_000_000_000_000_000L)

/** Accepts epoch seconds or milliseconds, and the ISO 8601 shapes APIs commonly send. */
private fun JsonElement.toTime(zone: ZoneId): ZonedDateTime? {
    val text = (this as? JsonPrimitive)?.content?.trim() ?: return null
    text.toNumber()?.let { number ->
        if (number.abs() > MAX_EPOCH) return null
        val value = number.toLong()
        val instant = if (value >= 100_000_000_000L) Instant.ofEpochMilli(value) else Instant.ofEpochSecond(value)
        return instant.atZone(zone)
    }
    fun <T> attempt(parse: () -> T): T? = try { parse() } catch (_: DateTimeException) { null }
    return attempt { OffsetDateTime.parse(text).atZoneSameInstant(zone) }
        ?: attempt { LocalDateTime.parse(text).atZone(zone) }
        ?: attempt { LocalDate.parse(text).atStartOfDay(zone) }
}
