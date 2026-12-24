package dev.tessera.core

import java.net.URI

internal object TemplateValidator {
    private val SOURCE_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")
    private val HEX = Regex("#[0-9A-Fa-f]{6}")
    private val HEADER_NAME = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
    private val COUNTER_ID = Regex("[a-z][a-z0-9_]{0,39}")
    private val AUTHORITY = Regex("""^https://([^/?#\\]+)[/?#\\]""")
    private const val MAX_PLACE = 80
    private const val MAX_ALERTS = 5
    private const val MAX_BUTTONS = 3

    fun validate(template: WidgetTemplate): List<Issue> = buildList {
        fun error(path: String, message: String) = add(Issue(message, path))
        fun warn(path: String, message: String) = add(Issue(message, path, isError = false))

        if (template.schema != WidgetTemplate.SCHEMA_VERSION) {
            error("schema", "Schema ${template.schema} is not supported by this version of the app")
        }
        if (template.name.isBlank()) error("name", "Give the widget a name")

        with(template.theme) {
            if (accent != Theme.DYNAMIC_ACCENT && !accent.matches(HEX)) {
                error("theme.accent", "Use a colour like #7CFFB2, or \"dynamic\"")
            }
            if (radius !in 0..48) error("theme.radius", "Must be from 0 to 48")
            if (padding !in 0..32) error("theme.padding", "Must be from 0 to 32")
        }

        template.sources.forEach { (name, source) ->
            val path = "sources.$name"
            if (!name.matches(SOURCE_NAME)) error(path, "Source names use letters, digits and _")
            if (source is NetworkSource && source.refreshMinutes < MIN_REFRESH_MINUTES) {
                error("$path.refreshMinutes", "Android refreshes widgets at most every $MIN_REFRESH_MINUTES minutes")
            }
            when (source) {
                is RestSource -> {
                    val problem = when {
                        // A key is saved for one host, which has to be plain to see.
                        Secrets.REFERENCE in source.url.substringAfter("://").takeWhile { it !in "/?#\\" } -> "A key can come after the host, not in it"
                        else -> keyProblem(source.url) ?: urlProblem(withoutKeys(source.url))
                    }
                    problem?.let { error("$path.url", it) }
                    if (Sharing.PLACEHOLDER in source.url) warn("$path.url", "Replace ${Sharing.PLACEHOLDER} with your own value")
                    source.headers.forEach { (header, value) ->
                        if (!header.matches(HEADER_NAME) || value.any { it !in ' '..'~' }) {
                            error("$path.headers.$header", "Not a valid HTTP header")
                        }
                        keyProblem(value)?.let { error("$path.headers.$header", it) }
                        if (Sharing.PLACEHOLDER in value) warn("$path.headers.$header", "Replace ${Sharing.PLACEHOLDER} with your own value")
                    }
                }
                is FeedSource -> {
                    if ("{{" in source.url) error("$path.url", "The address of a feed cannot hold {{ }}")
                    else urlProblem(source.url)?.let { error("$path.url", it) }
                }
                is WeatherSource -> when {
                    source.place.isBlank() -> error("$path.place", "Write the name of a town or city")
                    source.place.length > MAX_PLACE -> error("$path.place", "Use at most $MAX_PLACE characters")
                    "{{" in source.place -> error("$path.place", "The place cannot hold {{ }}")
                }
                is CounterSource -> {
                    if (!source.id.matches(COUNTER_ID)) {
                        error("$path.id", "Use up to 40 small letters, digits and _, starting with a letter")
                    }
                    if (source.goal != null && source.goal <= 0) error("$path.goal", "Must be above 0")
                }
                is StepsSource -> if (source.goal <= 0) error("$path.goal", "Must be above 0")
                is CalendarSource -> if (source.days !in 1..14) error("$path.days", "Must be from 1 to 14")
                is StaticSource, DeviceSource -> Unit
            }
        }
        val counters = mutableMapOf<String, CounterSource>()
        template.sources.forEach { (name, source) ->
            if (source is CounterSource && counters.getOrPut(source.id) { source } != source) {
                error("sources.$name", "Another counter here has the id \"${source.id}\". Give both the same goal and resets, or change the id")
            }
        }

        val checker = BindingChecker(template.sources, ::error)
        if (template.alerts.size > MAX_ALERTS) error("alerts", "A widget can have up to $MAX_ALERTS alerts")
        template.alerts.forEachIndexed { i, alert -> checker.alert("alerts[$i]", alert) }
        when (val layout = template.layout) {
            is DeckLayout -> {
                if (layout.cards.size !in 2..5) error("layout.cards", "A deck holds 2 to 5 cards")
                if (layout.rotateMinutes != 0 && layout.rotateMinutes < MIN_REFRESH_MINUTES) {
                    error("layout.rotateMinutes", "Use 0 for manual, or at least $MIN_REFRESH_MINUTES")
                }
                layout.cards.forEachIndexed { i, card -> checker.card("layout.cards[$i]", card) }
            }
            is Card -> checker.card("layout", layout)
        }
    }

    private fun urlProblem(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return "Not a valid URL"
        return when {
            !uri.scheme.equals("https", ignoreCase = true) -> "Only https:// addresses are allowed"
            uri.host.isNullOrEmpty() -> "Not a valid URL"
            else -> null
        }
    }

    /** The key itself is not known here, so a plain word stands in for it. */
    private fun withoutKeys(text: String) = text.replace(Secrets.REFERENCE, "key")

    private fun keyProblem(text: String): String? =
        if ("{{" !in withoutKeys(text)) null
        else "Only a key works here, such as {{ secret.name }}, named with small letters, digits and _"

    private class BindingChecker(val sources: Map<String, Source>, val error: (String, String) -> Unit) {

        fun card(path: String, card: Card) {
            tap("$path.tap", card.tap)
            color("$path.colors.value", card.colors?.value)
            color("$path.colors.accent", card.colors?.accent)
            color("$path.colors.background", card.colors?.background)
            when (card) {
                is MetricCard -> {
                    text("$path.label", card.label)
                    text("$path.value", card.value)
                    text("$path.delta", card.delta)
                    text("$path.caption", card.caption)
                    text("$path.progress.value", card.progress?.value)
                    text("$path.progress.max", card.progress?.max)
                    card.chart?.let { chart("$path.chart", it) }
                    if (card.buttons.size > MAX_BUTTONS) error("$path.buttons", "A card holds up to $MAX_BUTTONS buttons")
                    card.buttons.forEachIndexed { i, button ->
                        if (button.label.isBlank()) error("$path.buttons[$i].label", "Give the button a label")
                        text("$path.buttons[$i].label", button.label)
                        tap("$path.buttons[$i].tap", button.tap)
                    }
                }
                is ListCard -> {
                    text("$path.title", card.title)
                    text("$path.empty", card.empty)
                    bare("$path.items", card.items)
                    if (card.limit !in 1..MAX_ROWS) error("$path.limit", "Must be from 1 to $MAX_ROWS")
                    text("$path.row.title", card.row.title, inRow = true)
                    text("$path.row.subtitle", card.row.subtitle, inRow = true)
                    text("$path.row.trailing", card.row.trailing, inRow = true)
                    color("$path.row.color", card.row.color, inRow = true)
                    card.row.tap?.let { tap("$path.row.tap", it, inRow = true) }
                }
                is PhotoCard -> {
                    text("$path.title", card.title)
                    text("$path.text", card.text)
                    val image = text("$path.image", card.image)
                    if (!card.image.startsWith("https://") && !card.image.startsWith(LOCAL_IMAGE_PREFIX) && !card.image.startsWith("{{")) {
                        error("$path.image", "Use an https:// image, or pick a photo in the editor")
                    } else if (image != null) {
                        leak(image)?.let { error("$path.image", it) }
                    }
                }
                is TextCard -> {
                    text("$path.title", card.title)
                    text("$path.text", card.text)
                }
            }
        }

        fun alert(path: String, alert: Alert) {
            bare("$path.when", alert.condition)
            if (alert.message.isBlank()) error("$path.message", "Write what the notification says")
            text("$path.message", alert.message)
            text("$path.title", alert.title)
            if (alert.everyMinutes < MIN_REFRESH_MINUTES) error("$path.everyMinutes", "Must be at least $MIN_REFRESH_MINUTES")
        }

        private fun chart(path: String, chart: Chart) {
            if ((chart.values == null) == (chart.track == null)) {
                error(path, "Set either \"values\", for a list of numbers, or \"track\", for a number to record")
            }
            chart.values?.let { bare("$path.values", it) }
            chart.track?.let { bare("$path.track", it) }
            if (chart.days !in 1..90) error("$path.days", "Must be from 1 to 90")
        }

        private fun color(path: String, value: String?, inRow: Boolean = false) {
            val text = text(path, value, inRow) ?: return
            if (text.expressions.isEmpty() && value!!.isNotBlank() && WidgetColor.parse(value) == null) {
                error(path, "Use ${WidgetColor.names.joinToString()}, or a colour like #7CFFB2")
            }
        }

        private fun tap(path: String, value: String, inRow: Boolean = false) {
            CountTap.parse(value)?.let { return count(path, it) }
            text(path, value, inRow)
            if (value != TAP_REFRESH && value != TAP_NONE && !value.startsWith("https://") && !value.startsWith("{{")) {
                error(path, "Use \"$TAP_REFRESH\", \"$TAP_NONE\", an https:// link, or \"${TAP_ADD_PREFIX}name\" and \"${TAP_RESET_PREFIX}name\" for a counter")
            }
        }

        private fun count(path: String, tap: CountTap) {
            val source = sources[tap.source]
            when {
                source == null -> error(path, "There is no source called \"${tap.source}\"")
                source !is CounterSource -> error(path, "\"${tap.source}\" is not a counter, so a tap cannot change it")
                tap.amount != null && tap.number == null ->
                    error(path, "\"${tap.amount}\" is not an amount to add. Use a number, such as $TAP_ADD_PREFIX${tap.source}:2")
            }
        }

        /**
         * A picture is downloaded as soon as the widget is drawn, without anyone tapping it. An imported template could
         * therefore send what a key unlocks, or the calendar, to any server by writing it into the address of a picture.
         * So what a key unlocks may only be in an address on the host it came from, or be the whole address itself.
         */
        private fun leak(image: BoundText): String? {
            if (image.parts.firstOrNull().let { it is String && it.startsWith(LOCAL_IMAGE_PREFIX) }) return null
            fun name(root: Expression.Root?) = (root as? Expression.SourceRoot)
                ?.takeIf { it.property == Expression.Property.DATA }?.let { it.name ?: sources.keys.singleOrNull() }
            val first = image.parts.firstOrNull()
            val leaked = image.expressions.flatMap { it.roots }.mapNotNull(::name).find { name ->
                when (val source = sources[name]) {
                    is CalendarSource -> true
                    is RestSource -> source.usesKeys && when (first) {
                        is String -> authority(first).let { it == null || it != authority(source.url + "/") }
                        // With more text after it, a value that is empty would leave the host to the template.
                        is Expression -> name(first.direct) != name || image.parts.size > 1
                        else -> false
                    }
                    else -> false
                }
            }
            return leaked?.let { "This would send private data from \"$it\" to the site that the picture is on" }
        }

        private val RestSource.usesKeys get() = (headers.values + url).any { Secrets.namesIn(it).isNotEmpty() }

        /** The host with its port and all, or null when [text] ends before the host does. */
        private fun authority(text: String) = AUTHORITY.find(text)?.groupValues?.get(1)?.lowercase()

        /** The parsed text, unless there is an error in it. */
        private fun text(path: String, value: String?, inRow: Boolean = false): BoundText? =
            value?.let { check(path, inRow, { BoundText.parse(it) }, { text -> text.expressions }) }

        private fun bare(path: String, value: String) {
            if (value.trimStart().startsWith("{{")) return error(path, "Write this one without the {{ }} around it")
            check(path, false, { Expression.parse(value) }, { listOf(it) })
        }

        private fun <T> check(path: String, inRow: Boolean, parse: () -> T, expressions: (T) -> List<Expression>): T? {
            val parsed = try {
                parse()
            } catch (e: BindingSyntaxException) {
                error(path, e.message.orEmpty())
                return null
            }
            expressions(parsed).flatMap { it.roots }.distinct().forEach { root ->
                val name = (root as? Expression.SourceRoot)?.name
                when {
                    root == Expression.ItemRoot ->
                        if (!inRow) error(path, "@ is the current item, so it only works inside \"row\"")
                    name == null -> if (sources.size != 1) error(path, "\$ on its own needs exactly one source. Use \$name")
                    name !in sources -> error(path, "There is no source called \"$name\"")
                }
            }
            return parsed
        }
    }
}

/** RemoteViews columns hold at most ten children, and the header takes two of them. */
const val MAX_ROWS = 8
