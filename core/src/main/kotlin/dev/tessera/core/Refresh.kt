package dev.tessera.core

import java.security.MessageDigest

/** Decides what a background run should do, so that the worker itself has nothing to work out. */
object RefreshPlanner {
    /** WorkManager may run a little early. Without slack, a source would then wait a whole extra period. */
    private const val SLACK_MILLIS = 2 * 60_000L

    /** How often to wake for these widgets, or null when nothing on them can change by itself. */
    fun periodMinutes(templates: Collection<WidgetTemplate>): Long? {
        val intervals = templates.flatMap { template ->
            template.sources.values.mapNotNull { source ->
                when (source) {
                    is RestSource -> source.refreshMinutes
                    DeviceSource -> MIN_REFRESH_MINUTES
                    is StaticSource -> null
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

/** Hosts this template will contact, to show before an import is saved. */
val WidgetTemplate.hosts: Set<String>
    get() = buildSet {
        sources.values.filterIsInstance<RestSource>().forEach { source ->
            runCatching { java.net.URI(source.url).host }.getOrNull()?.let(::add)
        }
        cards.filterIsInstance<PhotoCard>().filter { it.image.startsWith("https://") }.forEach { card ->
            // The address may hold bindings, so it is not necessarily a valid URI.
            add(card.image.removePrefix("https://").substringBefore('/').substringBefore('?'))
        }
    }

/** Identifies a request, so widgets that ask for the same thing share one cached response. */
val RestSource.cacheKey: String
    get() = sha256(url + "\n" + headers.toSortedMap().entries.joinToString("\n") { "${it.key}:${it.value}" })

fun sha256(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
