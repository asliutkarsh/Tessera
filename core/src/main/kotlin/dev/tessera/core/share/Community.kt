package dev.tessera.core.share

import dev.tessera.core.isNestedTooDeep
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.net.URLEncoder

/** A widget that somebody has published. [by] is their name on GitHub. */
class CommunityWidget(val id: String, val name: String, val by: String?, val width: Float, val height: Float, words: List<String>) {
    private val words = (name.split(' ', '-') + words + listOfNotNull(by)).map { it.lowercase() }

    /** Whether each word of the [search] is the beginning of one that belongs to this widget. */
    fun matches(search: String) = search.lowercase().split(' ', ',').all { part -> words.any { it.startsWith(part) } }
}

/** Widgets that people publish on a branch of the repository. What is there comes from strangers, and is read that way. */
object Community {
    const val HOME = "https://raw.githubusercontent.com/asliutkarsh/Tessera/community/"
    private const val ISSUES = "https://github.com/asliutkarsh/Tessera/issues/new"

    /** GitHub refuses addresses that are longer than about 8,000 characters. */
    private const val MAX_ADDRESS = 7_500
    private const val MAX_WIDGETS = 5_000
    private const val MAX_WORDS = 30

    private val ID = Regex("[a-z0-9-]{1,60}")
    private val LOGIN = Regex("[A-Za-z0-9-]{1,39}")

    /** Characters that cannot be seen, some of which turn the words around them. One of them holds emoji together. */
    private val UNSEEN = Regex("""[\p{Cc}\p{Cf}&&[^\u200D]]""")

    /** Null for something that is no list. An entry with a mistake is left out. */
    fun read(index: String): List<CommunityWidget>? {
        if (isNestedTooDeep(index)) return null
        val root = try {
            Json.parseToJsonElement(index) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
        return (root?.get("widgets") as? JsonArray ?: return null).asSequence().mapNotNull { (it as? JsonObject)?.let(::widget) }.distinctBy { it.id }.take(MAX_WIDGETS).toList()
    }

    private fun widget(entry: JsonObject): CommunityWidget? {
        fun text(key: String) = (entry[key] as? JsonPrimitive)?.contentOrNull
        fun length(key: String) = (entry[key] as? JsonPrimitive)?.doubleOrNull?.toFloat()?.takeIf { it in 40f..2000f }
        return CommunityWidget(
            id = text("id")?.takeIf(ID::matches) ?: return null,
            name = text("name")?.replace(UNSEEN, "")?.trim()?.take(60)?.ifEmpty { null } ?: return null,
            by = text("by")?.takeIf(LOGIN::matches),
            width = length("width") ?: return null,
            height = length("height") ?: return null,
            words = (entry["words"] as? JsonArray).orEmpty().take(MAX_WORDS).mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
        )
    }

    /** The form to publish a widget with. [hasLink] is false if the link is too long to be filled in already. */
    class Form(val address: String, val hasLink: Boolean)

    fun publish(name: String, link: String): Form {
        val form = "$ISSUES?template=widget.yml&title=${encode("Widget: $name")}"
        val filled = "$form&link=${encode(link)}"
        return if (filled.length <= MAX_ADDRESS) Form(filled, hasLink = true) else Form(form, hasLink = false)
    }

    /** The form to say that something is wrong with a widget. */
    fun report(id: String) = "$ISSUES?template=report.yml&widget=${encode(id)}"

    private fun encode(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
}
