package dev.tessera.core.ai

import dev.tessera.core.Sharing
import dev.tessera.core.TemplateParser
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Keys for the user's data are no business of the company that writes the widget. */
internal object HiddenKeys {
    private val ADDRESS = Regex("""https://(?:\{\{[^}]*\}\}|[^\s"'<>])+""")

    /** The name of a key instead of the key, such as `Bearer {{ secret.github }}`. There is nothing to hide in it. */
    private val REFERENCE = Regex("""([A-Za-z]{1,10} )?\{\{\s*secret\.\w+\s*\}\}""")

    /** Null when [json] cannot be read, because then the keys cannot be found either. */
    fun inTemplate(json: String): String? = try {
        putBack(Sharing.export(json).json, json) { it.matches(REFERENCE) }
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: ClassCastException) {
        null
    }

    /** Addresses that people paste often have their key in them. */
    fun inText(text: String): String = ADDRESS.replace(text) { match ->
        val template = buildJsonObject { putJsonObject("sources") { putJsonObject("it") { put("url", match.value) } } }
        parseOrNull(inTemplate(template.toString()).orEmpty()).at("sources").at("it").at("url").string.orEmpty()
    }

    /** Puts back what [inTemplate] took out of [original]. */
    fun restore(answer: String, original: String): String = putBack(answer, original) { true }

    /**
     * An answer may have been written by a stranger, through the data of an API. So a value only returns to the header or
     * query parameter it was taken from, in a request to the same server. Anywhere else the placeholder stays.
     */
    private fun putBack(json: String, original: String, isWanted: (String) -> Boolean): String {
        val root = parseOrNull(json) as? JsonObject ?: return json
        val sources = root["sources"] as? JsonObject ?: return json
        val origins = parseOrNull(original).at("sources") as? JsonObject ?: return json
        val restored = JsonObject(sources.mapValues { (name, source) ->
            val server = server(source)
            if (source !is JsonObject || server == null) return@mapValues source
            val sameServer = origins.filterValues { server(it) == server }

            /** The source may have a new name. Then two different values for one place leave open which is meant. */
            fun find(read: (JsonElement) -> String?): JsonPrimitive {
                val value = sameServer[name]?.let(read) ?: sameServer.values.mapNotNull(read).distinct().singleOrNull()
                return JsonPrimitive(value?.takeIf(isWanted) ?: Sharing.PLACEHOLDER)
            }
            JsonObject(source.mapValues { (key, value) ->
                when {
                    key == "url" -> JsonPrimitive(
                        withPath(withParameters(value.string.orEmpty()) { parameter -> find { parameters(it)[parameter] }.content }) { before ->
                            find { path(it).getOrNull(before.size)?.takeIf { _ -> path(it).take(before.size) == before } }.content
                        },
                    )
                    key == "headers" && value is JsonObject -> JsonObject(value.mapValues { (header, content) ->
                        if (content.string == Sharing.PLACEHOLDER) find { header(it, header) } else content
                    })
                    else -> value
                }
            })
        })
        if (restored == sources) return json
        return TemplateParser.json.encodeToString(JsonElement.serializer(), JsonObject(root + ("sources" to restored)))
    }

    private fun header(source: JsonElement, name: String): String? =
        (source.at("headers") as? JsonObject)?.entries?.find { it.key.equals(name, ignoreCase = true) }?.value?.string

    /** Replaces placeholders in the query of [url]. */
    private fun withParameters(url: String, value: (String) -> String): String {
        val query = query(url)
        val filled = query.split('&').joinToString("&") { parameter ->
            val name = parameter.substringBefore('=')
            if (parameter == "$name=${Sharing.PLACEHOLDER}") "$name=${value(name)}" else parameter
        }
        return if (filled == query) url else url.replaceFirst("?$query", "?$filled")
    }

    /** Replaces placeholders in the path of [url]. [value] gets the parts that come before one. */
    private fun withPath(url: String, value: (List<String>) -> String): String {
        val end = url.indexOfAny(charArrayOf('?', '#')).let { if (it < 0) url.length else it }
        val filled = url.substring(0, end).split('/').fold(emptyList<String>()) { before, part ->
            before + if (part == Sharing.PLACEHOLDER) value(before) else part
        }
        return filled.joinToString("/") + url.substring(end)
    }

    private fun path(source: JsonElement): List<String> = source.at("url").string.orEmpty().substringBefore('#').substringBefore('?').split('/')

    private fun parameters(source: JsonElement): Map<String, String> = query(source.at("url").string.orEmpty()).split('&')
        .associate { it.substringBefore('=') to it.substringAfter('=', "") }

    private fun query(url: String) = url.substringBefore('#').substringAfter('?', "")

    /** Scheme, host and port, read by the library that will make the request. */
    private fun server(source: JsonElement): String? =
        source.at("url").string?.toHttpUrlOrNull()?.let { "${it.scheme}://${it.host}:${it.port}" }
}
