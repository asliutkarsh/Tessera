package dev.tessera.core

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLEncoder

/** A key the user saved. It is only ever sent to [host]. */
data class Secret(val name: String, val host: String, val value: String) {
    override fun toString() = "Secret($name, $host)"
}

object Secrets {
    /** Names are what templates write in `{{ secret.name }}`. */
    val NAME = Regex("[a-z][a-z0-9_]{0,39}")

    internal val REFERENCE = Regex("""\{\{\s*secret\.(${NAME.pattern})\s*\}\}""")

    /** Anything that was meant as a reference, so that a mistake in it is not sent as it stands. */
    private val ATTEMPT = Regex("""\{\{\s*secret\b""")

    /** The names of the keys that a text refers to. */
    fun namesIn(text: String): Set<String> = REFERENCE.findAll(text).map { it.groupValues[1] }.toSet()

    sealed interface Resolved {
        data class Ready(val url: String, val headers: Map<String, String>) : Resolved {
            override fun toString() = "Ready"
        }

        /** A key is missing, or belongs to another host. */
        data class Refused(val message: String) : Resolved
    }

    /** Fills in the keys of a request, refusing any that were not saved for the host it goes to. */
    suspend fun resolve(source: RestSource, find: suspend (String) -> Secret?): Resolved {
        val texts = source.headers.values + source.url
        if (texts.none(ATTEMPT::containsMatchIn)) return Resolved.Ready(source.url, source.headers)
        if (texts.any { ATTEMPT.containsMatchIn(REFERENCE.replace(it, "")) }) {
            return Resolved.Refused("Write a key as {{ secret.name }}, with small letters, digits and _")
        }
        val server = server(source.url, "a")
        if (server == null || server != server(source.url, "b")) return Resolved.Refused("In a URL, a key can only stand after the host")
        if (!server.isHttps) return Resolved.Refused("Keys are only sent to https:// addresses")

        val values = texts.flatMap(::namesIn).distinct().associateWith { name ->
            val secret = find(name) ?: return Resolved.Refused("Save a key called $name for ${server.host}")
            if (hostOf(secret.host) != server.host) {
                return Resolved.Refused("The key $name is for ${secret.host}, not ${server.host}")
            }
            if (secret.value.any { it !in ' '..'~' }) {
                return Resolved.Refused("The key $name has a line break or a character that cannot be sent. Save it again")
            }
            secret.value
        }
        fun fill(text: String, write: (String) -> String) = REFERENCE.replace(text) { write(values.getValue(it.groupValues[1])) }
        return Resolved.Ready(
            url = fill(source.url) { URLEncoder.encode(it, "UTF-8").replace("+", "%20") },
            headers = source.headers.mapValues { (_, value) -> fill(value) { it } },
        )
    }

    /**
     * Where a request goes when every key is [filler]. Two fillers that lead to different servers, or to none, mean
     * that a key could change the server. OkHttp makes the request, so OkHttp also has to be the one to read the address.
     */
    private fun server(url: String, filler: String): HttpUrl? = REFERENCE.replace(url, filler).toHttpUrlOrNull()?.resolve("/")

    /** People save a key for `API.GitHub.com` or for `https://api.github.com` as well. */
    private fun hostOf(address: String): String? = "https://${address.trim().substringAfter("://")}".toHttpUrlOrNull()?.host
}

/** Names of the keys this template needs. */
val WidgetTemplate.secrets: Set<String>
    get() = sources.values.filterIsInstance<RestSource>()
        .flatMapTo(linkedSetOf()) { source -> (source.headers.values + source.url).flatMap(Secrets::namesIn) }
