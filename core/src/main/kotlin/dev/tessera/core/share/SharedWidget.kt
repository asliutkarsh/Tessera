package dev.tessera.core.share

import dev.tessera.core.CounterReset
import dev.tessera.core.CounterSource
import dev.tessera.core.FeedSource
import dev.tessera.core.NetworkSource
import dev.tessera.core.RestSource
import dev.tessera.core.Source
import dev.tessera.core.WeatherSource
import dev.tessera.core.motion.Motion
import dev.tessera.core.motion.Parsed
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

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
        private val HOLE = Regex("""\{([^{}]*)\}""")
        private val QUOTED = Regex("""'([^']*)'|"([^"]*)"""")
        private val NAME = Regex("""[A-Za-z_$][A-Za-z0-9_]*""")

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

        /** Null when a formula in it decides. */
        private fun host(address: String): String? = authority(address).substringAfterLast('@').substringBefore(':').lowercase().takeIf { it.isNotEmpty() && '{' !in it }

        internal fun carriesKey(address: String): Boolean =
            '@' in authority(address) || PARAMETER.findAll(address).any { SECRET.containsMatchIn(it.groupValues[1].replace(NEW_WORD, "-").lowercase()) }

        /**
         * Whether a tap could open a page with something in its address that only this phone knows, such as the next appointment.
         * That is so if what it does is worked out from such a source, and there is a part of an address to put it in.
         */
        private fun tells(card: Motion): Boolean {
            // How often something was tapped is how a widget remembers which page it shows.
            val own = card.sources.filterValues { it !is NetworkSource && (it as? CounterSource)?.resets != CounterReset.NEVER }.keys
            val sent = card.sources.filterValues { it is NetworkSource }.keys
            val names = card.root["let"] as? JsonObject ?: JsonObject(emptyMap())
            return (card.root["taps"] as? JsonArray).orEmpty().any { tap ->
                val order = (tap as? JsonObject)?.get("do")
                val texts = (order as? JsonArray ?: listOf(order)).mapNotNull { (it as? JsonPrimitive)?.content }
                val used = mutableSetOf<String>()
                var hasSlash = texts.any { '/' in it.replace(HOLE, "") }
                val open = ArrayDeque(texts.flatMap { text -> HOLE.findAll(text).map { it.groupValues[1] } })
                while (open.isNotEmpty()) {
                    val formula = open.removeFirst()
                    hasSlash = hasSlash || QUOTED.findAll(formula).any { '/' in it.value }
                    NAME.findAll(formula.replace(QUOTED, " ")).map { it.value }.filter(used::add).forEach { name ->
                        val value = names[name]
                        if (value is JsonPrimitive && value.isString) open += value.content else if (value != null) hasSlash = hasSlash || '/' in value.toString()
                    }
                }
                fun isUsed(source: String) = used.any { it == source || it.substringBeforeLast('_') == source }
                own.any(::isUsed) && (hasSlash || sent.any(::isUsed))
            }
        }
    }
}
