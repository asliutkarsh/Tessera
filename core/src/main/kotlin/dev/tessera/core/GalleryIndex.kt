package dev.tessera.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

data class GalleryEntry(val author: String?, val json: String, val template: WidgetTemplate)

/** `{ "schema": 1, "widgets": [{ "author": "…", "template": { … } }] }`: one download holds everything a gallery shows. */
object GalleryIndex {
    const val MAX_BYTES = 4 * 1024 * 1024L
    private const val SCHEMA = 1
    private const val MAX_ENTRIES = 300
    private const val MAX_AUTHOR = 40

    /** Entries this version of the app cannot read are left out. Null means that this is not a gallery. */
    fun parse(text: String): List<GalleryEntry>? {
        if (text.length > MAX_BYTES || isNestedTooDeep(text)) return null
        val root = try {
            TemplateParser.json.parseToJsonElement(text) as? JsonObject ?: return null
        } catch (_: SerializationException) {
            return null
        }
        if (((root["schema"] as? JsonPrimitive)?.intOrNull ?: SCHEMA) != SCHEMA) return null
        val widgets = root["widgets"] as? JsonArray ?: return null
        return widgets.asSequence().mapNotNull(::entry).take(MAX_ENTRIES).toList()
    }

    private fun entry(node: JsonElement): GalleryEntry? {
        val template = (node as? JsonObject)?.get("template") as? JsonObject ?: return null
        val json = TemplateParser.json.encodeToString(JsonElement.serializer(), template)
        val parsed = TemplateParser.parse(json) as? ParseResult.Valid ?: return null
        return GalleryEntry(author((node["author"] as? JsonPrimitive)?.contentOrNull), json, parsed.template)
    }

    /** A name comes from a stranger and stands next to the app's own text, so it must not be able to pass for it. */
    private fun author(name: String?): String? {
        val plain = name.orEmpty().take(MAX_AUTHOR * 4)
            .map { if (it.isISOControl() || it.isWhitespace()) ' ' else it }
            .filterNot { it.category == CharCategory.FORMAT }
            .joinToString("").replace(Regex(" +"), " ").trim()
        return plain.take(MAX_AUTHOR).trim().trimEnd { it.isHighSurrogate() }.ifEmpty { null }
    }
}
