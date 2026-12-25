package dev.tessera.core.share

import dev.tessera.core.CounterReset
import dev.tessera.core.CounterSource
import dev.tessera.core.FeedSource
import dev.tessera.core.NetworkSource
import dev.tessera.core.RestSource
import dev.tessera.core.Source
import dev.tessera.core.WeatherSource
import dev.tessera.core.motion.Motion
import dev.tessera.core.motion.MotionPainter
import dev.tessera.core.motion.Parsed
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What came of reading a widget that goes from one person to another. */
sealed interface Opened

enum class Unreadable : Opened {
    /** Cut off, changed on the way, or no widget at all. */
    DAMAGED,

    /** It asks for something that this version does not know. */
    TOO_NEW,

    /** A tap would put into an address what only the phone of its owner knows. */
    TELLS_TOO_MUCH,
}

/** A widget on its way from one person to another. [json] is the drawing without the headers of its requests, which may hold a key. */
class SharedWidget private constructor(val json: String, val motion: Motion) : Opened {
    private val cards = motion.cards.ifEmpty { listOf(motion) }

    /** Where the weather is from. */
    val places: List<String> = motion.sources.values.filterIsInstance<WeatherSource>().map { it.place.trim() }.filter(String::isNotEmpty).distinct()

    /** The hosts that it reads from. */
    val hosts: List<String> = motion.sources.values.mapNotNull { it.address?.let(::host) }.distinct()

    /** The hosts of the pages that a tap can open, as far as they are written in the drawing. */
    val pages: List<String> = cards.flatMap { card -> addresses(card.root["taps"]) + addresses(card.root["let"]) }.mapNotNull(::host).distinct()

    /** Whether a tap can open a page that is only known when it is tapped. */
    val opensUnknown: Boolean = cards.any { card -> card.sources.filterValues { it is NetworkSource }.keys.let { sent -> reaches(card).any { it.opensUnknown(sent) } } }

    /** The hosts of addresses that seem to carry a key or a name. Whoever gets the widget could use it. */
    val secrets: List<String> = (motion.sources.values.mapNotNull { it.address } + addresses(motion.root)).filter(::carriesKey).mapNotNull(::host).distinct()

    /** What a file with it is called. */
    val fileName: String get() = motion.name.replace(NOT_IN_FILES, " ").trim(' ', '.').ifEmpty { "Widget" } + ".tessera.json"

    companion object {
        private val NOT_IN_FILES = Regex("""[\\/:*?"<>|\p{Cntrl}\s]+""")
        private val ADDRESS = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
        private val PARAMETER = Regex("""[?&;#]([^=&;#?/]+)=[^&;#]""")
        private val SECRET = Regex("""(^|[-_.])(auth|authorization|sig|signature|pwd|passwd|jwt)\d*$|(key|token|secret|password|appid)s?\d*$""")
        private val NEW_WORD = Regex("""(?<=[a-z])(?=[A-Z])""")
        private val NUMBER = Regex("""-?(0|[1-9]\d*)(\.\d+)?([eE][+-]?\d+)?""")

        /** Reads a drawing that came from somebody else, or that is about to go to somebody else. */
        fun open(text: String): Opened {
            val root = when (val parsed = Motion.parse(text.removePrefix("\uFEFF"))) {
                is Parsed.Right -> parsed.motion.root
                is Parsed.Wrong -> return if (parsed.problems.any { "data" in it.where }) Unreadable.TOO_NEW else Unreadable.DAMAGED
            }
            if ("draw" !in root && "stack" !in root) return Unreadable.DAMAGED
            val json = clean(root).toString()
            val motion = (Motion.parse(json) as? Parsed.Right)?.motion ?: return Unreadable.DAMAGED
            return if (motion.cards.ifEmpty { listOf(motion) }.any(::tells)) Unreadable.TELLS_TOO_MUCH else SharedWidget(json, motion)
        }

        private fun clean(root: JsonObject): JsonObject = JsonObject(
            root.mapValues { (key, value) ->
                when {
                    key == "data" && value is JsonObject -> JsonObject(value.mapValues { (_, source) -> strict(if (source is JsonObject) JsonObject(source - "headers") else source) })
                    key == "stack" && value is JsonArray -> JsonArray(value.map { if (it is JsonObject) clean(it) else it })
                    else -> strict(value)
                }
            },
        )

        /** AI models write `.5` and leave out quotes. That is fine here, but every other program would stumble over it. */
        private fun strict(json: JsonElement): JsonElement = when (json) {
            is JsonObject -> JsonObject(json.mapValues { (_, value) -> strict(value) })
            is JsonArray -> JsonArray(json.map(::strict))
            is JsonNull -> json
            is JsonPrimitive ->
                if (json.isString || NUMBER.matches(json.content)) json
                else json.booleanOrNull?.let(::JsonPrimitive) ?: json.doubleOrNull?.takeIf(Double::isFinite)?.let(::JsonPrimitive) ?: JsonPrimitive(json.content)
        }

        private val Source.address: String?
            get() = when (this) {
                is RestSource -> url
                is FeedSource -> url
                else -> null
            }

        /** Every address in it, other than those in examples of an answer. */
        private fun addresses(json: JsonElement?): List<String> = when (json) {
            is JsonObject -> json.filterKeys { it != "sample" }.values.flatMap(::addresses)
            is JsonArray -> json.flatMap(::addresses)
            is JsonPrimitive -> if (json.isString) ADDRESS.findAll(json.content).map { it.value }.toList() else emptyList()
            null -> emptyList()
        }

        private fun authority(address: String) = address.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')

        /** The one that is really asked, however the address is written. Null when it has none, or when a formula in it decides. */
        private fun host(address: String): String? = address.toHttpUrlOrNull()?.host?.takeIf { '{' !in it }

        internal fun carriesKey(address: String): Boolean =
            '@' in authority(address) || PARAMETER.findAll(address).any { SECRET.containsMatchIn(it.groupValues[1].replace(NEW_WORD, "-").lowercase()) }

        /**
         * Whether a tap could tell a web page something that only this phone knows, such as the next appointment. It does so in the
         * address, and also when it is only there, or only in that place, because of it. Rather one too many than one too few.
         */
        private fun tells(card: Motion): Boolean {
            val sent = card.sources.filterValues { it is NetworkSource }.keys
            // How often something was tapped is how a widget remembers which page it shows. That tells nothing, unless a tap puts it there.
            val counters = card.sources.filterValues { (it as? CounterSource)?.resets == CounterReset.NEVER }.keys
            val own = (card.sources.keys - sent - counters).toMutableSet()
            val taps = reaches(card)
            do {
                val told = counters.filter { counter -> counter !in own && taps.any { it.changes(counter) && it.uses(own) } }
            } while (own.addAll(told))
            return taps.any { it.uses(own) && it.opensPage(sent) }
        }

        private fun reaches(card: Motion): List<Reach> {
            val names = card.root["let"] as? JsonObject ?: JsonObject(emptyMap())
            return (card.root["taps"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().map { Reach(it, names) }
        }
    }

    /** What a [tap] is worked out from, with everything that the names in it stand for. */
    private class Reach(tap: JsonObject, private val names: JsonObject) {
        private val orders = texts(tap["do"])
        private val inOrders = used(orders.map { it.substringAfter('{', "") })
        private val inAll = inOrders + used(texts(JsonObject(tap - "do" - "label")))

        /** All that is written in the orders, other than formulas: a page can only be opened if there is a part of its address in it. */
        private val written = orders.map { order -> MotionPainter.HOLE.replace(order) { hole -> hole.groupValues[1].let { quoted(MotionPainter.formulaIn(it)) + MotionPainter.patternIn(it).orEmpty() } } } +
            inOrders.mapNotNull { names[it] }.flatMap { if (it is JsonPrimitive) texts(it).map(::quoted) else texts(it) }

        fun uses(sources: Set<String>) = inAll.isAny(sources)

        /** Whether it may set this counter. */
        fun changes(counter: String) = orders.any { order -> order.split(':').let { parts -> parts.take(2).any { '{' in it } || parts.getOrNull(1)?.trim() == counter } }

        /** Whether it can open a page of the web. What comes from the network, one of the sources in [sent], may be an address. */
        fun opensPage(sent: Set<String>) = orders.any { order ->
            val start = order.substringBefore('{').trimStart()
            when {
                '{' !in order || start.length >= HTTPS.length -> start.startsWith(HTTPS, ignoreCase = true)
                start.isNotEmpty() -> HTTPS.startsWith(start, ignoreCase = true)
                else -> written.any { '/' in it } || inOrders.isAny(sent)
            }
        }

        /** Whether it opens one that nobody can name before it is tapped. */
        fun opensUnknown(sent: Set<String>) = opensPage(sent) && orders.any { !PLAIN.containsMatchIn(it.trimStart()) }

        private fun Set<String>.isAny(sources: Set<String>) = any { it in sources || it.substringBeforeLast('_') in sources }

        private fun used(texts: List<String>): Set<String> {
            val used = mutableSetOf<String>()
            val open = ArrayDeque(texts)
            while (open.isNotEmpty()) NAME.findAll(open.removeFirst()).map { it.value }.filter(used::add).forEach { open += texts(names[it]) }
            return used
        }

        private companion object {
            const val HTTPS = "https://"
            val NAME = Regex("""[A-Za-z_$][A-Za-z0-9_]*""")
            val QUOTED = Regex("""'([^']*)'|"([^"]*)"""")

            /** The host is written down, and it is the end of it. */
            val PLAIN = Regex("""^https://[^/?#{}\\@]+([/?#]|$)""", RegexOption.IGNORE_CASE)

            fun quoted(formula: String) = QUOTED.findAll(formula).joinToString(" ") { it.value }

            fun texts(json: JsonElement?): List<String> = when (json) {
                is JsonObject -> json.values.flatMap(::texts)
                is JsonArray -> json.flatMap(::texts)
                is JsonPrimitive -> if (json.isString) listOf(json.content) else emptyList()
                null -> emptyList()
            }
        }
    }
}
