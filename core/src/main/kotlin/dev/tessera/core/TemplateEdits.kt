package dev.tessera.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * Edits work on the JSON tree, like [Sharing], so the rest of what the author wrote stays as it was.
 * They expect a valid template, and hand back anything else as it is.
 */
object TemplateEdits {
    private const val MAX_NAME = 24

    /** Left in the place of a value whose source is gone, the same as for a value that is missing. */
    private const val NOTHING = BoundText.MISSING

    /** A valid source name that is not in use yet, made from a host or a word. */
    fun freeName(json: String, wish: String): String {
        val word = if ('.' in wish && ' ' !in wish.trim()) siteName(wish.trim()) else wish
        val base = word.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(MAX_NAME).trimEnd('_')
            .let { if (it.isEmpty()) "data" else if (it[0].isDigit()) "_$it" else it }
        val taken = (parse(json)?.get("sources") as? JsonObject)?.keys.orEmpty()
        return (sequenceOf(base) + generateSequence(2) { it + 1 }.map { "$base$it" }).first { it !in taken }
    }

    /** The part of a host people know it by: `coingecko` for `api.coingecko.com`, `bbc` for `news.bbc.co.uk`. */
    private fun siteName(address: String): String {
        val labels = address.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore(':').split('.')
        val name = labels.dropLast(1).filter { it.isNotEmpty() }
        val isDouble = name.size > 1 && name.last() in setOf("co", "com", "org", "net", "gov", "gouv", "ac", "edu")
        return (if (isDouble) name.dropLast(1) else name).lastOrNull().orEmpty()
    }

    /** Adds a source, or replaces the one with this name. The result is only as valid as [source] itself. */
    fun putSource(json: String, name: String, source: Source): String = edit(json) { root ->
        val sources = root["sources"] as? JsonObject ?: JsonObject(emptyMap())
        // `$` on its own stands for the only source, and there is about to be another.
        val only = sources.keys.singleOrNull()?.takeIf { it != name }
        val named = if (only == null) root else root.mapValues { (key, value) ->
            if (key == "layout" || key == "alerts") value.mapExpressions(key) { expression -> nameRoots(expression, only) } else value
        }.let(::JsonObject)
        named.with("sources", sources.with(name, encode(Source.serializer(), source)))
    }

    /**
     * What would change if this source were removed, in words such as "card 2" or "an alert". Ask before calling
     * [removeSource] when this is not empty.
     */
    fun usesOf(json: String, name: String): List<String> {
        val root = parse(json) ?: return emptyList()
        val reads = Reads(root, name)
        val cards = root.cards.withIndex().filter { reads.anywhereIn(it.value) }.map { "card ${it.index + 1}" }
        val alerts = (root["alerts"] as? JsonArray).orEmpty().count(reads::anywhereIn)
        return cards + listOfNotNull(if (alerts == 0) null else if (alerts == 1) "an alert" else "$alerts alerts")
    }

    /**
     * Removes a source with everything that reads it, so the template is still valid. Optional parts of a card and
     * whole alerts go, a text that has to be there gets a dash, and a list or photo without its data becomes a text card.
     */
    fun removeSource(json: String, name: String): String = edit(json) { root ->
        val sources = root["sources"] as? JsonObject ?: return@edit root
        if (name !in sources) return@edit root
        val reads = Reads(root, name)
        val alerts = (root["alerts"] as? JsonArray).orEmpty().filterNot(reads::anywhereIn)
        root.withCards { _, card -> without(card, reads) }
            .withOrWithout("alerts", JsonArray(alerts).takeIf { alerts.isNotEmpty() })
            .withOrWithout("sources", JsonObject(sources - name).takeIf { it.isNotEmpty() })
    }

    fun addAlert(json: String, alert: Alert): String = edit(json) { root ->
        root.with("alerts", JsonArray((root["alerts"] as? JsonArray).orEmpty() + encode(Alert.serializer(), alert)))
    }

    fun removeAlert(json: String, index: Int): String = edit(json) { root ->
        val alerts = (root["alerts"] as? JsonArray).orEmpty().filterIndexed { i, _ -> i != index }
        root.withOrWithout("alerts", JsonArray(alerts).takeIf { alerts.isNotEmpty() })
    }

    /** The slots of card [card] that [node] can fill. */
    fun slotsFor(json: String, card: Int, node: JsonNode): List<Slot> {
        val root = parse(json) ?: return emptyList()
        val target = root.cards.getOrNull(card) ?: return emptyList()
        if (node.expression.isEmpty()) return emptyList()
        return Slot.entries.filter { slot -> filled(root, target, slot, node) != null }
    }

    /**
     * Shows [node] in card [card], with a filter that suits the kind of value. Always returns a valid template: one that
     * is the same as before when [slot] is not among [slotsFor], or when the source of [node] is not in the template.
     */
    fun bind(json: String, card: Int, slot: Slot, node: JsonNode): String {
        if (node.expression.isEmpty()) return json
        val edited = edit(json) { root ->
            root.withCards { i, target -> if (i == card) filled(root, target, slot, node) ?: target else target }
        }
        return if (TemplateParser.parse(edited) is ParseResult.Valid) edited else json
    }

    /** [card] with [node] in it, or null when it does not go there. */
    private fun filled(root: JsonObject, card: JsonObject, slot: Slot, node: JsonNode): JsonObject? {
        val source = sourceOf(root, node)
        val type = card.string("type")
        val value = node.value
        val isSingle = value is JsonPrimitive
        val number = value.toNumber()
        val shown = JsonPrimitive(ValueFormat(source).show(node.expression, node.label, value))
        fun metric() = asMetric(root, card)
        fun set(key: String) = card.with(key, shown).takeIf { isSingle }
        fun valueOf(text: JsonPrimitive) = if (type == "text") card.with("text", text) else metric()?.with("value", text)
        return when (slot) {
            Slot.VALUE -> when {
                type == "photo" -> card.with("image", JsonPrimitive("{{ ${node.expression} }}")).takeIf { value.isWebAddress }
                isSingle -> valueOf(shown)
                value is JsonArray && !node.isNumbers -> valueOf(JsonPrimitive("{{ ${node.expression} | count }}"))
                else -> null
            }
            Slot.LABEL -> set(if (type == "metric") "label" else "title")
            Slot.CAPTION -> when (type) {
                "photo" -> set("text")
                "list" -> null
                else -> metric()?.with("caption", shown)?.takeIf { isSingle }
            }
            Slot.DELTA -> if (number == null || type == "list") null
            else metric()?.with("delta", JsonPrimitive(ValueFormat(source).change(node.expression, node.label, number)))
            Slot.PROGRESS -> {
                val goal = goalOf(source, node)
                if (number == null || type == "list" || goal == null && number !in BigDecimal.ZERO..BigDecimal(100)) null
                else metric()?.with("progress", encode(Progress.serializer(), Progress("{{ ${node.expression} }}", goal ?: "100")))
            }
            Slot.CHART -> chartValues(node)?.takeIf { type != "list" }?.let { values ->
                val isHistory = source is CounterSource || source is StepsSource
                metric()?.withChart("values", values, ChartKind.BARS.takeIf { isHistory })
            }
            Slot.TRACK -> if (number == null || type == "list") null else metric()?.withChart("track", node.expression, null)
            Slot.LIST -> if (type == "photo") null else asList(card, node, source)
        }
    }

    /** A photo stays a photo: a number has nowhere to go on it, and the picture would be lost. */
    private fun asMetric(root: JsonObject, card: JsonObject): JsonObject? {
        val (label, value) = when (card.string("type")) {
            "metric" -> return card
            "text" -> (card.string("title") ?: root.string("name").orEmpty().asPlainText()) to card.string("text")
            "list" -> card.string("title") to "{{ ${card.string("items")} | count }}"
            else -> return null
        }
        return card(card, "metric", "label" to JsonPrimitive(label), "value" to JsonPrimitive(value))
    }

    /** A new card that keeps what any type of card can have. */
    private fun card(old: JsonObject, type: String, vararg fields: Pair<String, JsonElement>) =
        JsonObject(linkedMapOf<String, JsonElement>("type" to JsonPrimitive(type)) + fields + old.filterKeys { it == "tap" || it == "colors" })

    private fun JsonObject.withChart(key: String, expression: String, kind: ChartKind?): JsonObject {
        val old = (this["chart"] as? JsonObject).orEmpty() - "values" - "track"
        val kinds = if (kind == null || "kind" in old) emptyMap() else mapOf("kind" to encode(ChartKind.serializer(), kind))
        return with("chart", JsonObject(mapOf(key to JsonPrimitive(expression)) + old + kinds))
    }

    /** For a counter, how full a bar is depends on its goal. */
    private fun goalOf(source: Source?, node: JsonNode): String? {
        val counter = node.expression.removeSuffix(".value")
        val hasGoal = source is StepsSource || source is CounterSource && source.goal != null
        return "{{ $counter.goal }}".takeIf { hasGoal && node.label == "value" && counter != node.expression }
    }

    private fun sourceOf(root: JsonObject, node: JsonNode): Source? {
        val name = node.expression.drop(1).takeWhile { it.isLetterOrDigit() || it == '_' }
        val source = (root["sources"] as? JsonObject)?.get(name) ?: return null
        return runCatching { TemplateParser.json.decodeFromJsonElement(Source.serializer(), source) }.getOrNull()
    }

    private val JsonNode.isNumbers get() = (value as? JsonArray)?.let { list -> list.isNotEmpty() && list.all { it.toNumber() != null } } == true

    /** An expression for the numbers in [node]: itself, or the last column of `[[time, price], …]`, or the first number of each object. */
    private fun chartValues(node: JsonNode): String? {
        val items = node.value as? JsonArray ?: return null
        if (items.size < 2) return null
        if (node.isNumbers) return node.expression
        val every = if (node.isColumn) node else node.children.firstOrNull { it.isColumn } ?: return null
        val columns = every.children.filter { it.isNumbers && it.expression.isNotEmpty() }
        return if (items.first() is JsonArray) columns.lastOrNull()?.expression
        else columns.firstOrNull { ValueFormat.isQuantity(it.label, (it.value as JsonArray).first()) }?.expression
    }

    private fun asList(card: JsonObject, node: JsonNode, source: Source?): JsonObject? {
        val items = node.value as? JsonArray ?: return null
        if (items.isEmpty() || node.isNumbers) return null
        val row = RowGuess(items, ValueFormat(source)).row() ?: return null
        val fields = mapOf("items" to JsonPrimitive(node.expression), "row" to encode(RowTemplate.serializer(), row))
        // A list keeps its own title and limit when it is pointed at something else.
        if (card.string("type") == "list") return JsonObject(card + fields)
        return card(card, "list", "title" to JsonPrimitive(node.title), *fields.toList().toTypedArray())
    }

    /** The last name in the path, as `[0]` says little about what is in there. */
    private val JsonNode.title: String
        get() = Regex("[A-Za-z][A-Za-z0-9_-]*").findAll(expression).lastOrNull()?.value.orEmpty()
            .replace(Regex("[_-]+"), " ").trim().replaceFirstChar { it.uppercase() }.ifEmpty { "Items" }

    /** Text that is not meant to hold a binding must not start one. */
    private fun String.asPlainText() = replace("{{", "")

    private fun without(card: JsonObject, reads: Reads): JsonObject {
        if (reads.anywhereIn(card["items"], "items") || reads.anywhereIn(card["image"])) {
            val title = card["title"]?.let { "title" to JsonPrimitive(reads.blankedOut(it)) }
            return card(without(JsonObject(card - "items" - "image"), reads), "text", *listOfNotNull(title, "text" to JsonPrimitive(NOTHING)).toTypedArray())
        }
        return JsonObject(card.mapNotNull { (key, value) ->
            val kept: JsonElement? = when {
                !reads.anywhereIn(value, key) -> value
                key in TEXTS -> JsonPrimitive(reads.blankedOut(value))
                key == "row" -> without(value as JsonObject, reads)
                key == "colors" -> (value as JsonObject).filterNot { reads.anywhereIn(it.value) }.takeIf { it.isNotEmpty() }?.let(::JsonObject)
                key == "buttons" -> (value as JsonArray).filterNot { reads.anywhereIn(it) }.takeIf { it.isNotEmpty() }?.let(::JsonArray)
                else -> null
            }
            kept?.let { key to it }
        }.toMap())
    }

    /** What has to stay in a card, even if there is nothing to put there. */
    private val TEXTS = setOf("label", "value", "title", "text", "empty")

    /** Finds what reads the source called [name] in a template. */
    private class Reads(root: JsonObject, private val name: String) {
        private val only = (root["sources"] as? JsonObject)?.keys?.singleOrNull()

        private fun reads(expression: Expression) =
            expression.roots.any { it is Expression.SourceRoot && (it.name ?: only) == name }

        fun anywhereIn(node: JsonElement?, key: String = ""): Boolean = when (node) {
            is JsonObject -> node.any { anywhereIn(it.value, it.key) }
            is JsonArray -> node.any { anywhereIn(it, key) }
            is JsonPrimitive -> when {
                !node.isString -> false
                key in BARE -> reads(Expression.parse(node.content))
                key == "tap" && CountTap.parse(node.content) != null -> CountTap.parse(node.content)?.source == name
                else -> BoundText.parse(node.content).expressions.any(::reads)
            }
            null -> false
        }

        fun blankedOut(text: JsonElement): String = HOLE.replace((text as JsonPrimitive).content) { hole ->
            if (reads(Expression.parse(hole.groupValues[1]))) NOTHING else hole.value
        }
    }

    /** Fields that are an expression as a whole, without the braces. */
    private val BARE = setOf("items", "values", "track", "when")
    private val HOLE = Regex("""\{\{((?:[^'"}]++|'[^']*'|"[^"]*"|\}(?!\}))*+)\}\}""")

    /** A quoted text, a filter with its argument, or a `$` without a name. Only the last is to be changed. */
    private val BARE_ROOT = Regex("""'[^']*'|"[^"]*"|\|\s*[\w-]+\s*:(?:[^'"|)]++|'[^']*'|"[^"]*")*+|\$(?![A-Za-z0-9_])""")

    private fun nameRoots(expression: String, name: String) =
        BARE_ROOT.replace(expression) { if (it.value == "$") "$$name" else it.value }

    private fun JsonElement.mapExpressions(key: String, change: (String) -> String): JsonElement = when {
        this is JsonObject -> JsonObject(mapValues { it.value.mapExpressions(it.key, change) })
        this is JsonArray -> JsonArray(map { it.mapExpressions(key, change) })
        this !is JsonPrimitive || !isString -> this
        key in BARE -> JsonPrimitive(change(content))
        else -> JsonPrimitive(HOLE.replace(content) { "{{" + change(it.groupValues[1]) + "}}" })
    }

    private fun parse(json: String): JsonObject? =
        if (TemplateParser.parse(json) is ParseResult.Valid) TemplateParser.json.parseToJsonElement(json) as JsonObject else null

    private fun edit(json: String, change: (JsonObject) -> JsonObject): String {
        val root = parse(json) ?: return json
        return TemplateParser.json.encodeToString(JsonElement.serializer(), change(root))
    }

    private fun <T> encode(serializer: KSerializer<T>, value: T): JsonElement =
        TemplateParser.json.encodeToJsonElement(serializer, value)

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    /** Replaces [key] where it is. A new one goes before the layout, which people expect to come last. */
    private fun JsonObject.with(key: String, value: JsonElement): JsonObject {
        if (key in this || "layout" !in this) return JsonObject(this + (key to value))
        return JsonObject(filterKeys { it != "layout" } + (key to value) + ("layout" to getValue("layout")))
    }

    private fun JsonObject.withOrWithout(key: String, value: JsonElement?) = if (value == null) JsonObject(this - key) else with(key, value)

    private val JsonObject.cards: List<JsonObject>
        get() {
            val layout = getValue("layout") as JsonObject
            return (layout["cards"] as? JsonArray)?.map { it as JsonObject } ?: listOf(layout)
        }

    private fun JsonObject.withCards(change: (Int, JsonObject) -> JsonObject): JsonObject {
        val layout = getValue("layout") as JsonObject
        val changed = cards.mapIndexed(change)
        return with("layout", if ("cards" in layout) layout.with("cards", JsonArray(changed)) else changed.single())
    }
}

private val JsonElement.isWebAddress get() = this is JsonPrimitive && isString && content.startsWith("https://")

/** Chooses how to write a value, going by its name and by what it looks like now. */
internal class ValueFormat(private val source: Source?) {

    /** Text with a binding for [expression], of which [value] is the present value and [key] the name. */
    fun show(expression: String, key: String, value: JsonElement): String {
        fun hole(filter: String) = "{{ $expression | $filter }}"
        val plain = "{{ $expression }}"
        if (value !is JsonPrimitive || value is JsonNull) return plain
        if (!value.isString && value.booleanOrNull != null) return "{{ $expression ? 'Yes' : 'No' }}"
        val words = wordsOf(key)
        date(words, value.content)?.let { return hole(it) }
        val number = value.toNumber() ?: return if ('\n' in value.content.trim()) hole("line") else plain
        val currency = words.find { it in CURRENCIES }
        return when {
            source is WeatherSource && key in TEMPERATURES -> hole("number:0") + "°"
            words.lastOrNull() in IDENTIFIERS -> plain
            words.any { it in CHANGES } -> change(expression, key, number)
            isPercent(words) || source is WeatherSource && key == "rain" || words.lastOrNull() == "level" && "battery" in expression ->
                hole(if (number.isWhole || number.abs() >= BigDecimal.TEN) "percent" else "percent:2")
            currency != null -> hole("currency:${currency.uppercase()}")
            number.abs() >= BigDecimal(1000) || number.scale() > 2 && number.abs() >= SMALLEST_WITH_TWO_DECIMALS -> hole("number")
            else -> plain
        }
    }

    /** With a plus or minus sign, which also gives a delta its colour. */
    fun change(expression: String, key: String, number: BigDecimal): String {
        val words = wordsOf(key)
        // CoinGecko's `inr_24h_change` is a percentage, while its `price_change_24h` is an amount.
        val percent = isPercent(words) || words.takeLast(2) == listOf("24h", "change")
        return "{{ $expression | signed:${if (number.isWhole && !percent) 0 else 2} }}" + if (percent) "%" else ""
    }

    private fun isPercent(words: List<String>) = words.any { it in PERCENTAGES }

    /** A filter for a date or time, or null when [text] is neither. */
    private fun date(words: List<String>, text: String): String? {
        val time = if (text.toNumber() == null) isoMillis(text) else epochMillis(words, text)
        return when {
            time == null -> if (runCatching { LocalDate.parse(text) }.isSuccess) "date:EEE d MMM" else null
            source is WeatherSource -> "date:HH:mm"
            source is CalendarSource || source is DeviceSource || time > System.currentTimeMillis() -> "date:EEE HH:mm"
            time > System.currentTimeMillis() - YEAR_MILLIS -> "ago"
            else -> "date:d MMM yyyy"
        }
    }

    private fun isoMillis(text: String): Long? = runCatching { OffsetDateTime.parse(text).toInstant() }
        .recoverCatching { LocalDateTime.parse(text).toInstant(ZoneOffset.UTC) }.getOrNull()?.toEpochMilli()

    /** Many numbers are as large as a timestamp, so the name has to say that it is one. */
    private fun epochMillis(words: List<String>, text: String): Long? {
        val number = text.toLongOrNull()?.takeIf { words.any { word -> word in TIMES } } ?: return null
        return when (number) {
            in EPOCH_SECONDS -> number * 1000
            in EPOCH_SECONDS.first * 1000..EPOCH_SECONDS.last * 1000 -> number
            else -> null
        }
    }

    companion object {
        private const val YEAR_MILLIS = 365 * 24 * 60 * 60_000L

        /** From 2001 to 2065. */
        private val EPOCH_SECONDS = 1_000_000_000L..3_000_000_000L
        private val SMALLEST_WITH_TWO_DECIMALS = BigDecimal("0.01")
        private val WORD = Regex("[A-Z]?[a-z]+|[A-Z]+(?![a-z])|[0-9]+[a-z]*")
        private val TEMPERATURES = setOf("temp", "feels", "high", "low")
        private val IDENTIFIERS = setOf("id", "code", "year", "version", "number", "no", "zip", "pin", "phone", "port", "isbn", "sku", "build", "position", "index")
        private val CHANGES = setOf("change", "delta", "diff", "difference", "gain", "gains", "growth", "return", "returns")
        private val PERCENTAGES = setOf("percent", "percentage", "pct", "humidity", "probability")
        private val TIMES = setOf(
            "time", "date", "timestamp", "ts", "at", "updated", "created", "modified", "published", "expires", "expiry",
            "start", "end", "next", "last", "since", "until", "due", "deadline", "sunrise", "sunset",
        )

        /** Not every ISO code: `all`, `top` and `try` are more often words than money. */
        private val CURRENCIES = "aed aud brl cad chf cny czk dkk eur gbp hkd idr ils inr jpy krw mxn myr nok nzd pln sar sek sgd thb twd usd vnd zar"
            .split(' ').toSet()

        /** `inr_24h_change` and `priceChange` in small letters, word by word. */
        fun wordsOf(key: String): List<String> = WORD.findAll(key).map { it.value.lowercase() }.toList()

        /** Whether a number says how much of something there is, rather than which one it is or when it was. */
        fun isQuantity(key: String, value: JsonElement): Boolean {
            val words = wordsOf(key)
            return value.toNumber() != null && words.lastOrNull() !in IDENTIFIERS &&
                ValueFormat(null).epochMillis(words, (value as JsonPrimitive).content) == null
        }

        private val BigDecimal.isWhole get() = signum() == 0 || stripTrailingZeros().scale() <= 0
    }
}

/** Picks what to show of the items of an array, going by the names that APIs commonly use. */
private class RowGuess(items: JsonArray, private val format: ValueFormat) {
    private class Field(val expression: String, val key: String, val depth: Int, val value: JsonPrimitive) {
        val name = key.lowercase().filter { it.isLetterOrDigit() }
    }

    private val sample = items.filterNot { it is JsonNull }.take(JsonNode.ITEMS_TO_COMPARE)
    private val fields: List<Field> = sample.flatMap { fieldsOf(it, "@", "", 0) }
        // One that most items lack would leave gaps in the list.
        .groupBy { it.expression }.values.filter { it.size * 2 >= sample.size }.map { it.first() }
        .sortedBy { it.depth }

    private fun fieldsOf(node: JsonElement, path: String, key: String, depth: Int): List<Field> = when {
        node is JsonNull || path.isEmpty() || depth > MAX_DEPTH -> emptyList()
        node is JsonPrimitive -> listOf(Field(path, key, depth, node))
        node is JsonObject -> with(JsonNode) { node.flatMap { (name, value) -> fieldsOf(value, path.member(name), name, depth + 1) } }
        // An array inside an item is one more list, but an item that is an array is a row of values.
        depth == 0 -> (node as JsonArray).flatMapIndexed { i, value -> fieldsOf(value, "$path[$i]", "", depth + 1) }
        else -> emptyList()
    }

    fun row(): RowTemplate? {
        val texts = fields.filter { !it.value.isWebAddress && it.value.content.isNotBlank() && (it.value.isString || it.value.booleanOrNull == null) }
        val title = texts.best(TITLES) ?: texts.firstOrNull { it.value.toNumber() == null } ?: texts.firstOrNull() ?: fields.firstOrNull() ?: return null
        val rest = texts - title
        val trailing = rest.filter { it.value.content.length <= MAX_TRAILING || format.show("@", it.key, it.value).contains('|') }
            .let { short -> short.best(TRAILING) ?: short.firstOrNull { it.name.isEmpty() && it.value.toNumber() != null } }
        val subtitle = (rest - setOfNotNull(trailing)).best(SUBTITLES)
        val link = fields.filter { it.depth == 1 && it.value.isWebAddress && "://api." !in it.value.content }.best(LINKS)
        return RowTemplate(
            title = shown(title),
            subtitle = subtitle?.let(::shown),
            trailing = trailing?.let(::shown),
            tap = link?.let { "{{ ${it.expression} }}" },
        )
    }

    private fun shown(field: Field) = format.show(field.expression, field.key, field.value)

    /** The one closest to the item itself, and among those the one whose name comes first in [names]. */
    private fun List<Field>.best(names: List<String>): Field? =
        filter { it.name in names }.minWithOrNull(compareBy({ it.depth }, { names.indexOf(it.name) }))

    private companion object {
        const val MAX_DEPTH = 3
        const val MAX_TRAILING = 24
        val TITLES = (
            "title name headline subject label question message fullname displayname login username symbol place city country " +
                "date day time text description summary content"
            ).split(' ')
        val SUBTITLES = (
            "subtitle author creator artist user username login name description text location place category summary " +
                "team company calendar symbol language type"
            ).split(' ')
        val TRAILING = (
            "price currentprice value amount total nav score rating high temp temperature count stars stargazerscount points votes status " +
                "start startdate date time publishedat updatedat createdat state duration change"
            ).split(' ')
        val LINKS = "htmlurl link permalink weburl url href".split(' ')
    }
}
