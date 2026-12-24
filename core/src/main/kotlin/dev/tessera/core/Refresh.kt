package dev.tessera.core

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.MessageDigest
import java.time.ZoneOffset
import java.util.Locale

/** Decides what a background run should do, so that the worker itself has nothing to work out. */
object RefreshPlanner {
    /** WorkManager may run a little early. Without slack, a source would then wait a whole extra period. */
    private const val SLACK_MILLIS = 2 * 60_000L

    /** How often to wake for these widgets, or null when nothing on them can change by itself. */
    fun periodMinutes(templates: Collection<WidgetTemplate>): Long? {
        val intervals = templates.flatMap { template ->
            template.sources.values.mapNotNull { source ->
                when (source) {
                    is NetworkSource -> source.refreshMinutes
                    is StaticSource, is CounterSource -> null
                    else -> MIN_REFRESH_MINUTES
                }
            } + listOfNotNull(template.rotateMinutes)
        }
        return intervals.minOrNull()?.coerceAtLeast(MIN_REFRESH_MINUTES)?.toLong()
    }

    /** [last] is the time of the last attempt. A clock that moved backwards counts as due. */
    fun isDue(intervalMinutes: Int, last: Long?, now: Long): Boolean =
        last == null || now < last || now - last >= intervalMinutes * 60_000L - SLACK_MILLIS
}

/** Minutes between automatic page turns, or null when the widget does not rotate. */
val WidgetTemplate.rotateMinutes: Int?
    get() = (layout as? DeckLayout)?.rotateMinutes?.takeIf { it > 0 }

/** Whether something on this widget is counted by the day, so that it has to be drawn again at midnight. */
val WidgetTemplate.changesAtMidnight: Boolean
    get() = sources.values.any { source ->
        when (source) {
            is CounterSource -> source.resets != CounterReset.NEVER
            is StepsSource, is CalendarSource -> true
            else -> false
        }
    }

/**
 * Hosts this template will contact, to show before an import is saved. The address of an image can also come
 * from a response, and then it cannot be known up front.
 */
val WidgetTemplate.hosts: Set<String>
    get() = buildSet {
        sources.values.forEach { source ->
            when (source) {
                is RestSource -> add(hostOf(source.url))
                is FeedSource -> add(hostOf(source.url))
                is WeatherSource -> addAll(Weather.HOSTS)
                else -> Unit
            }
        }
        val photos = cards.filterIsInstance<PhotoCard>()
        photos.forEach { add(hostOf(it.image)) }
        // An address can also be put together from values in the template itself.
        if (photos.any { "{{" in it.image }) {
            Renderer.render(this@hosts, emptyMap(), FormatContext(Locale.ROOT, ZoneOffset.UTC, 0)).cards
                .forEach { card -> add((card as? RenderedCard.Photo)?.image?.let(::hostOf)) }
        }
    }.filterNotNullTo(linkedSetOf())

private val HOLE = Regex("""\{\{.*?\}\}""")

/** Read by OkHttp, because that is what connects. Null when a binding decides on the host. */
private fun hostOf(url: String): String? {
    if (!url.startsWith("https://", ignoreCase = true)) return null
    fun host(filler: String) = HOLE.replace(url, filler).toHttpUrlOrNull()?.host
    return host("a").takeIf { it == host("b") }
}

/** Identifies a request, so widgets that ask for the same thing share one cached response. */
val NetworkSource.cacheKey: String
    get() = when (this) {
        // Keys are still references here, so their values never become part of it.
        is RestSource -> sha256(url + "\n" + headers.toSortedMap().entries.joinToString("\n") { "${it.key}:${it.value}" })
        is FeedSource -> sha256("feed\n$url")
        is WeatherSource -> sha256("weather\n${place.trim().lowercase()}\n$units")
    }

fun sha256(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
