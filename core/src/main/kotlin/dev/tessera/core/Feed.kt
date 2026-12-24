package dev.tessera.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.ext.DefaultHandler2
import java.io.IOException
import java.io.StringReader
import java.nio.charset.Charset
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import javax.xml.parsers.SAXParserFactory

/** Reads RSS 2.0, RSS 1.0 and Atom. */
object Feed {
    private const val MAX_ITEMS = 30

    fun toJson(bytes: ByteArray): JsonObject? = toJson(decode(bytes))

    /** Null when this is not a feed, or when it declares entities, which is how a small document unpacks into a huge one. */
    fun toJson(xml: String): JsonObject? {
        // Stray blank lines at the start and control characters are common, and neither is allowed in XML.
        val text = xml.removePrefix("\uFEFF").trimStart().replace(CONTROL, "")
        val handler = Handler(declaresEntities = "<!ENTITY" in text)
        try {
            SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader.apply {
                contentHandler = handler
                entityResolver = handler
                errorHandler = handler
                setProperty("http://xml.org/sax/properties/lexical-handler", handler)
                parse(InputSource(StringReader(text)))
            }
        } catch (_: EnoughItems) {
            // The rest of the document is not needed.
        } catch (_: SAXException) {
            return null
        } catch (_: IOException) {
            return null
        }
        return handler.toJson()
    }

    private val CONTROL = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]")
    private val DECLARED = Regex("""^\s*<\?xml[^>]*?encoding\s*=\s*["']([A-Za-z0-9._-]+)["']""")

    private fun decode(bytes: ByteArray): String {
        fun startsWith(vararg prefix: Int) = bytes.size >= prefix.size && prefix.indices.all { bytes[it] == prefix[it].toByte() }
        val charset = when {
            startsWith(0xFE, 0xFF) || startsWith(0x00, 0x3C) -> Charsets.UTF_16BE
            startsWith(0xFF, 0xFE) || startsWith(0x3C, 0x00) -> Charsets.UTF_16LE
            startsWith(0xEF, 0xBB, 0xBF) -> Charsets.UTF_8
            else -> DECLARED.find(String(bytes, 0, minOf(bytes.size, 200), Charsets.ISO_8859_1))
                ?.let { runCatching { Charset.forName(it.groupValues[1]) }.getOrNull() }
                // A document that can be read byte by byte this far is not in UTF-16, whatever it says.
                ?.takeUnless { it.name().startsWith("UTF-16") }
        }
        return String(bytes, charset ?: Charsets.UTF_8)
    }

    private class EnoughItems : SAXException()

    /** The Android parser does not report entity declarations, so [declaresEntities] has to come from the text. */
    private class Handler(private val declaresEntities: Boolean) : DefaultHandler2() {
        private val channel = mutableMapOf<String, String>()
        private val items = mutableListOf<Map<String, String>>()
        private var item: MutableMap<String, String>? = null

        private val path = mutableListOf<String>()
        private var field: String? = null
        private var fieldDepth = 0
        private val text = StringBuilder()

        override fun startDTD(name: String?, publicId: String?, systemId: String?) {
            if (declaresEntities) throw SAXException()
        }

        override fun resolveEntity(name: String?, publicId: String?, baseURI: String?, systemId: String?) = InputSource(StringReader(""))

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            val parent = path.lastOrNull()
            if (parent == null && localName !in ROOTS) throw SAXException()
            path += localName
            if (field != null) {
                // Atom may hold XHTML as real elements instead of as text.
                if (localName !in INLINE_TAGS) text.append(' ')
                return
            }
            val name = fieldOf(uri, localName, qName, parent) ?: return
            val href = attributes.getValue("href")
            when {
                name == "item" -> if (item == null) item = mutableMapOf()
                name == "link" && href != null ->
                    if ((attributes.getValue("rel") ?: "alternate") == "alternate") store("link", href)
                else -> {
                    field = name
                    fieldDepth = path.size
                    text.setLength(0)
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (field == null) return
            val part = String(ch, start, length.coerceAtMost(MAX_MARKUP - text.length).coerceAtLeast(0))
            text.append(if (path.size == fieldDepth) part else part.replace("&", "&amp;").replace("<", "&lt;"))
        }

        /** An entity from a DTD that was not loaded. It is most likely one of HTML's. */
        override fun skippedEntity(name: String) {
            if (field != null) text.append('&').append(name).append(';')
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            val name = field
            when {
                name != null && path.size == fieldDepth -> {
                    store(name, text.toString())
                    field = null
                }
                name != null -> if (localName !in INLINE_TAGS) text.append(' ')
                localName == "item" || localName == "entry" -> {
                    item?.let(items::add)
                    item = null
                }
            }
            path.removeAt(path.lastIndex)
            if (items.size == MAX_ITEMS) throw EnoughItems()
        }

        private fun store(name: String, value: String) {
            val target = item ?: channel
            if (value.isNotBlank() && name !in target) target[name] = value.trim()
        }

        /** Only direct children count: an image in a feed has a title too, and so has the source of an entry. */
        private fun fieldOf(uri: String, localName: String, qName: String, parent: String?): String? {
            val isOwn = uri == ATOM || uri == RSS_1 || ':' !in qName
            return when {
                parent == "author" -> if (isOwn && localName == "name") "author" else null
                parent !in PARENTS -> null
                uri == DUBLIN_CORE -> when (localName) {
                    "creator" -> "author"
                    "date" -> "date"
                    else -> null
                }
                uri == CONTENT -> "content".takeIf { localName == "encoded" }
                !isOwn -> null
                else -> when (localName) {
                    "item", "entry" -> "item"
                    "title", "link", "content" -> localName
                    "description", "summary" -> "summary"
                    "pubDate", "published", "issued" -> "date"
                    "updated", "modified" -> "updated"
                    "guid", "id" -> "id"
                    // In Atom this holds a name element instead of text.
                    "author" -> localName.takeIf { uri != ATOM }
                    else -> null
                }
            }
        }

        fun toJson(): JsonObject = buildJsonObject {
            text("title", channel["title"]?.let(::plainText))
            text("link", channel["link"]?.let(::webLink))
            putJsonArray("items") { items.forEach { add(toJson(it)) } }
        }

        private fun toJson(item: Map<String, String>) = buildJsonObject {
            val summary = item["summary"]?.let(::plainText) ?: item["content"]?.let(::plainText)
            // Posts from Mastodon and other short-form feeds have no title.
            text("title", item["title"]?.let(::plainText) ?: summary)
            text("link", (item["link"] ?: item["id"]?.takeIf { it.startsWith("http") })?.let(::webLink))
            text("date", item["date"]?.let(::isoDate) ?: item["updated"]?.let(::isoDate))
            text("summary", summary)
            text("author", item["author"]?.let { EMAIL_WITH_NAME.matchEntire(it)?.groupValues?.get(1) ?: it }?.let(::plainText))
        }

        private fun JsonObjectBuilder.text(name: String, value: String?) {
            if (value != null) put(name, value)
        }

        /** Widgets open https links only, so an http one would do nothing when tapped. */
        private fun webLink(link: String) = if (link.startsWith("http://")) "https://" + link.removePrefix("http://") else link

        private companion object {
            const val ATOM = "http://www.w3.org/2005/Atom"
            const val RSS_1 = "http://purl.org/rss/1.0/"
            const val DUBLIN_CORE = "http://purl.org/dc/elements/1.1/"
            const val CONTENT = "http://purl.org/rss/1.0/modules/content/"
            val ROOTS = setOf("rss", "RDF", "feed")
            val PARENTS = setOf("channel", "feed", "RDF", "item", "entry")

            /** Some feeds put a whole article in every item. The start is enough for a summary. */
            const val MAX_MARKUP = 8_000

            /** RSS asks for `mail@example.com (Name)`. */
            val EMAIL_WITH_NAME = Regex("""\S+@\S+\s*\((.+)\)""")
        }
    }

    private const val MAX_TEXT = 300
    private val HIDDEN = Regex("""<(script|style)\b.*?(?:</\1\s*>|$)|<!--.*?(?:-->|$)""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val TAG = Regex("""<(/?)([A-Za-z][A-Za-z0-9-]*)([^<>]*)(?:>|$)""")
    private val SPACES = Regex("[\\s\\u00A0]+")
    private val INLINE_TAGS = "a abbr b bdi cite code del dfn em font i ins kbd mark q s samp small span strike strong sub sup time tt u var wbr"
        .split(' ').toSet()
    private val BLOCK_TAGS = ("article aside audio blockquote br center dd details div dl dt figcaption figure footer form h1 h2 h3 h4 h5 h6 header hr " +
        "iframe img li main nav ol p picture pre section source summary table tbody td tfoot th thead tr ul video").split(' ').toSet()

    /** Leaves alone what only looks like a tag, as in "How List<String> works". Null when there is no text. */
    private fun plainText(html: String): String? {
        val text = html.replace(HIDDEN, " ").replace(TAG) { match ->
            val (slash, name, attributes) = match.destructured
            when (name.lowercase()) {
                in INLINE_TAGS -> ""
                in BLOCK_TAGS -> " "
                else -> if (slash.isNotEmpty() || '=' in attributes) "" else match.value
            }
        }.replace(ENTITY) { entity(it.groupValues[1]) ?: it.value }.replace(SPACES, " ").trim()
        if (text.length <= MAX_TEXT) return text.ifEmpty { null }
        val end = text.lastIndexOf(' ', MAX_TEXT - 1).takeIf { it > MAX_TEXT * 3 / 4 } ?: (MAX_TEXT - 1)
        return text.substring(0, if (text[end - 1].isHighSurrogate()) end - 1 else end).trimEnd() + "…"
    }

    private val ENTITY = Regex("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[A-Za-z][A-Za-z0-9]{1,9});")

    /** The names of the characters from 160 to 255, in order. */
    private const val LATIN = "nbsp iexcl cent pound curren yen brvbar sect uml copy ordf laquo not shy reg macr deg plusmn sup2 sup3 acute micro " +
        "para middot cedil sup1 ordm raquo frac14 frac12 frac34 iquest Agrave Aacute Acirc Atilde Auml Aring AElig Ccedil Egrave Eacute Ecirc " +
        "Euml Igrave Iacute Icirc Iuml ETH Ntilde Ograve Oacute Ocirc Otilde Ouml times Oslash Ugrave Uacute Ucirc Uuml Yacute THORN szlig " +
        "agrave aacute acirc atilde auml aring aelig ccedil egrave eacute ecirc euml igrave iacute icirc iuml eth ntilde ograve oacute ocirc " +
        "otilde ouml divide oslash ugrave uacute ucirc uuml yacute thorn yuml"
    private val NAMED: Map<String, String> = LATIN.split(' ').withIndex().associate { (i, name) -> name to (160 + i).toChar().toString() } +
        mapOf(
            "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "ndash" to "–", "mdash" to "—", "lsquo" to "‘", "rsquo" to "’",
            "sbquo" to "‚", "ldquo" to "“", "rdquo" to "”", "bdquo" to "„", "hellip" to "…", "bull" to "•", "euro" to "€", "trade" to "™",
            "lsaquo" to "‹", "rsaquo" to "›", "ensp" to " ", "emsp" to " ", "thinsp" to " ", "zwnj" to "", "zwj" to "\u200D",
            "larr" to "←", "uarr" to "↑", "rarr" to "→", "darr" to "↓", "minus" to "−", "OElig" to "Œ", "oelig" to "œ", "Scaron" to "Š", "scaron" to "š",
        )

    private fun entity(name: String): String? {
        val code = when {
            !name.startsWith("#") -> return NAMED[name]
            name[1] in "xX" -> name.substring(2).toInt(16)
            else -> name.substring(1).toInt()
        }
        return when {
            // Browsers read these as Windows-1252, and old feeds count on it for quotes and dashes.
            code in 0x80..0x9F -> String(byteArrayOf(code.toByte()), Charset.forName("windows-1252"))
            code < 0x20 || !Character.isValidCodePoint(code) || code in 0xD800..0xDFFF -> " "
            else -> String(Character.toChars(code))
        }
    }

    private val RFC_822 = Regex("""(?:[A-Za-z]+\.?,?\s+)?(\d{1,2})[\s-]+([A-Za-z]{3})[a-z]*\.?[\s-]+(\d{4}|\d{2})\s+(\d{1,2}):(\d{2})(?::(\d{2}))?\s*(\S*).*""")
    private val MONTHS = "jan feb mar apr may jun jul aug sep oct nov dec".split(' ')
    private val ZONES = mapOf("EST" to -5, "EDT" to -4, "CST" to -6, "CDT" to -5, "MST" to -7, "MDT" to -6, "PST" to -8, "PDT" to -7)
    private val OFFSET = Regex("""([+-]\d{2}):?(\d{2})$""")

    /** Null for anything that is not a date in RFC 822 or ISO 8601. A date without an offset is taken to be in UTC. */
    private fun isoDate(text: String): String? = try {
        RFC_822.matchEntire(text.trim())?.destructured?.let { (day, month, year, hour, minute, second, zone) ->
            val fullYear = year.toInt().let { if (year.length == 4) it else if (it < 70) 2000 + it else 1900 + it }
            LocalDateTime.of(
                fullYear, MONTHS.indexOf(month.lowercase()) + 1, day.toInt(),
                hour.toInt(), minute.toInt(), second.ifEmpty { "0" }.toInt().coerceAtMost(59),
            ).atOffset(OFFSET.find(zone)?.let { ZoneOffset.of(it.groupValues[1] + ":" + it.groupValues[2]) } ?: ZoneOffset.ofHours(ZONES[zone] ?: 0)).toIso()
        } ?: isoOrNull(text.trim())
    } catch (_: DateTimeException) {
        null
    }

    private fun isoOrNull(text: String): String {
        if ('T' !in text && ' ' !in text) return LocalDate.parse(text).toString()
        val time = text.replaceFirst(' ', 'T').replace(" ", "").replace(OFFSET, "$1:$2")
        return runCatching { OffsetDateTime.parse(time) }.getOrElse { LocalDateTime.parse(time).atOffset(ZoneOffset.UTC) }.toIso()
    }
}
