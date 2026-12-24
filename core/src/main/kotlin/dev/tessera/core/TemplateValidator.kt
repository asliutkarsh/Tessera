package dev.tessera.core

import java.net.URI

internal object TemplateValidator {
    private val SOURCE_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")
    private val HEX = Regex("#[0-9A-Fa-f]{6}")
    private val HEADER_NAME = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")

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
            if (source is RestSource) {
                urlProblem(source.url)?.let { error("$path.url", it) }
                if (Sharing.PLACEHOLDER in source.url) warn("$path.url", "Replace ${Sharing.PLACEHOLDER} with your own value")
                if (source.refreshMinutes < MIN_REFRESH_MINUTES) {
                    error("$path.refreshMinutes", "Android refreshes widgets at most every $MIN_REFRESH_MINUTES minutes")
                }
                source.headers.forEach { (header, value) ->
                    if (!header.matches(HEADER_NAME) || value.any { it !in ' '..'~' }) {
                        error("$path.headers.$header", "Not a valid HTTP header")
                    }
                    if (Sharing.PLACEHOLDER in value) warn("$path.headers.$header", "Replace ${Sharing.PLACEHOLDER} with your own value")
                }
            }
        }

        val checker = BindingChecker(template.sources.keys, ::error)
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

    private class BindingChecker(val sources: Set<String>, val error: (String, String) -> Unit) {

        fun card(path: String, card: Card) {
            tap("$path.tap", card.tap)
            when (card) {
                is MetricCard -> {
                    text("$path.label", card.label)
                    text("$path.value", card.value)
                    text("$path.delta", card.delta)
                    text("$path.caption", card.caption)
                    text("$path.progress.value", card.progress?.value)
                    text("$path.progress.max", card.progress?.max)
                }
                is ListCard -> {
                    text("$path.title", card.title)
                    text("$path.empty", card.empty)
                    check("$path.items") { listOf(Expression.parse(card.items)) }
                    if (card.limit !in 1..MAX_ROWS) error("$path.limit", "Must be from 1 to $MAX_ROWS")
                    text("$path.row.title", card.row.title, inRow = true)
                    text("$path.row.subtitle", card.row.subtitle, inRow = true)
                    text("$path.row.trailing", card.row.trailing, inRow = true)
                    card.row.tap?.let { tap("$path.row.tap", it, inRow = true) }
                }
                is PhotoCard -> {
                    text("$path.title", card.title)
                    text("$path.text", card.text)
                    text("$path.image", card.image)
                    if (!card.image.startsWith("https://") && !card.image.startsWith(LOCAL_IMAGE_PREFIX) && !card.image.startsWith("{{")) {
                        error("$path.image", "Use an https:// image, or pick a photo in the editor")
                    }
                }
                is TextCard -> {
                    text("$path.title", card.title)
                    text("$path.text", card.text)
                }
            }
        }

        private fun tap(path: String, value: String, inRow: Boolean = false) {
            text(path, value, inRow)
            if (value != TAP_REFRESH && value != TAP_NONE && !value.startsWith("https://") && !value.startsWith("{{")) {
                error(path, "Use \"$TAP_REFRESH\", \"$TAP_NONE\" or an https:// link")
            }
        }

        private fun text(path: String, value: String?, inRow: Boolean = false) {
            if (value != null) check(path, inRow) { BoundText.parse(value).expressions }
        }

        private fun check(path: String, inRow: Boolean = false, parse: () -> List<Expression>) {
            val expressions = try {
                parse()
            } catch (e: BindingSyntaxException) {
                return error(path, e.message.orEmpty())
            }
            expressions.forEach { expression ->
                val name = when (val root = expression.root) {
                    Expression.ItemRoot -> {
                        if (!inRow) error(path, "@ is the current item, so it only works inside \"row\"")
                        return@forEach
                    }
                    is Expression.SourceRoot -> root.name
                    is Expression.UpdatedRoot -> root.name
                }
                when {
                    name == null && sources.size != 1 ->
                        error(path, "\$ on its own needs exactly one source. Use \$name")
                    name != null && name !in sources ->
                        error(path, "There is no source called \"$name\"")
                }
            }
        }
    }
}

/** RemoteViews columns hold at most ten children, and the header takes two of them. */
const val MAX_ROWS = 8
