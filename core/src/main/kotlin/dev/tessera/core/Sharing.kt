package dev.tessera.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLDecoder
import java.util.Base64
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/** Edits and exports work on the JSON tree, so keys keep the order the author gave them. */
object Sharing {
    const val PLACEHOLDER = "YOUR_VALUE"

    /** Headers that never hold a credential. Anything else is assumed to. */
    private val PUBLIC_HEADERS = setOf("accept", "accept-language", "content-type", "user-agent", "x-github-api-version")
    private val SECRET_PARAMETERS = setOf("auth", "code", "sig", "pwd", "appid")
    private val SECRET_ENDINGS = listOf("key", "token", "secret", "password", "signature")

    data class Export(val json: String, val removed: List<String>)

    /** A copy that is safe to hand to someone else: credentials become [PLACEHOLDER]. */
    fun export(json: String): Export {
        val root = TemplateParser.json.parseToJsonElement(json).jsonObject
        val removed = mutableListOf<String>()
        val sources = (root["sources"] as? JsonObject)?.mapValues { (name, source) ->
            JsonObject((source as JsonObject).mapValues { (key, value) ->
                when {
                    key == "headers" && value is JsonObject -> JsonObject(value.mapValues { (header, content) ->
                        if (header.lowercase() in PUBLIC_HEADERS) content
                        else PLACEHOLDER_NODE.also { removed += "$name: $header header" }
                    })
                    key == "url" && value is JsonPrimitive -> JsonPrimitive(redactUrl(value.content) { removed += "$name: $it in the URL" })
                    else -> value
                }
            })
        }
        val shared = if (sources == null) root else root.with("sources", JsonObject(sources))
        return Export(TemplateParser.json.encodeToString(JsonElement.serializer(), shared), removed)
    }

    /** Replaces only the theme, leaving the rest of what the author wrote alone. */
    fun withTheme(json: String, theme: Theme): String {
        val root = TemplateParser.json.parseToJsonElement(json).jsonObject
        val node = TemplateParser.json.encodeToJsonElement(Theme.serializer(), theme)
        return TemplateParser.json.encodeToString(JsonElement.serializer(), root.with("theme", node))
    }

    /** Matches `api_key` and `accessToken`, but not `keyword` or `zipcode`. */
    private fun isSecret(parameter: String): Boolean {
        val name = parameter.lowercase()
        return name in SECRET_PARAMETERS || SECRET_ENDINGS.any(name::endsWith)
    }

    /** Points the first photo card at [image]. */
    fun withPhoto(json: String, image: String): String {
        val root = TemplateParser.json.parseToJsonElement(json).jsonObject
        var done = false
        fun replace(node: JsonElement): JsonElement {
            val isPhoto = !done && node is JsonObject && (node["type"] as? JsonPrimitive)?.content == "photo"
            if (!isPhoto) return node
            done = true
            return (node as JsonObject).with("image", JsonPrimitive(image))
        }
        val layout = root["layout"] as? JsonObject ?: return json
        val cards = layout["cards"] as? JsonArray
        val edited = if (cards == null) replace(layout) else layout.with("cards", JsonArray(cards.map(::replace)))
        return TemplateParser.json.encodeToString(JsonElement.serializer(), root.with("layout", edited))
    }

    private val PLACEHOLDER_NODE = JsonPrimitive(PLACEHOLDER)

    private fun JsonObject.with(key: String, value: JsonElement) = JsonObject(LinkedHashMap(this).apply { put(key, value) })

    private fun redactUrl(url: String, onRemoved: (String) -> Unit): String {
        val withoutUser = url.replace(Regex("^(https://)[^/?#@]+@")) {
            onRemoved("sign-in")
            it.groupValues[1]
        }
        val query = withoutUser.indexOf('?')
        if (query < 0) return withoutUser
        val fragment = withoutUser.indexOf('#', query).let { if (it < 0) withoutUser.length else it }
        val parameters = withoutUser.substring(query + 1, fragment).split('&').joinToString("&") { parameter ->
            val name = parameter.substringBefore('=')
            if ('=' in parameter && isSecret(name)) {
                onRemoved(name)
                "$name=$PLACEHOLDER"
            } else parameter
        }
        return withoutUser.substring(0, query + 1) + parameters + withoutUser.substring(fragment)
    }
}

/**
 * `tessera://import?url=<https address>` or `tessera://import?data=<deflated, base64url JSON>`.
 * Either fits in a QR code, which the phone's own camera can open.
 */
sealed interface ImportLink {
    data class Remote(val url: String) : ImportLink
    data class Inline(val json: String) : ImportLink

    companion object {
        const val SCHEME = "tessera"

        fun parse(link: String): ImportLink? {
            val uri = runCatching { URI(link.trim()) }.getOrNull() ?: return null
            if (uri.scheme.equals("https", ignoreCase = true)) return Remote(uri.toString())
            if (uri.scheme != SCHEME || uri.host != "import") return null
            val parameters = uri.rawQuery.orEmpty().split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            parameters["data"]?.let { return inflate(it)?.let(::Inline) }
            val url = parameters["url"]?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() } ?: return null
            return if (url.startsWith("https://")) Remote(url) else null
        }

        fun create(json: String): String {
            val bytes = ByteArrayOutputStream()
            DeflaterOutputStream(bytes).use { it.write(json.toByteArray()) }
            return "$SCHEME://import?data=" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray())
        }

        /** Links come from strangers, so a small one must not be able to unpack into a huge document. */
        private fun inflate(data: String): String? = runCatching {
            InflaterInputStream(ByteArrayInputStream(Base64.getUrlDecoder().decode(data))).use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > TemplateParser.MAX_LENGTH) return null
                }
                out.toString("UTF-8")
            }
        }.getOrNull()
    }
}
