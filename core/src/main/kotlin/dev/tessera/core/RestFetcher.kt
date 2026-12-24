package dev.tessera.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ProtocolException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

sealed interface FetchResult {
    class Success(val body: ByteArray) : FetchResult

    /** [mayPass] is set when it says nothing about the address, because the phone is offline or the server is busy. */
    data class Failure(val message: String, val mayPass: Boolean = false) : FetchResult
}

class RestFetcher(client: OkHttpClient = OkHttpClient()) {

    private class OwnHeaders(val host: String, val names: Set<String>)

    private val client = client.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .followSslRedirects(false)
        // OkHttp drops only Authorization when a redirect leaves the host. An API key can be in any header.
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            val own = request.tag(OwnHeaders::class.java)
            if (own == null || own.host == request.url.host) chain.proceed(request)
            else chain.proceed(request.newBuilder().apply { own.names.forEach(::removeHeader) }.build())
        }
        .build()

    suspend fun fetchJson(source: RestSource): FetchResult {
        val result = fetch(source.url, source.headers, MAX_JSON_BYTES)
        if (result !is FetchResult.Success) return result
        return if (isJson(result.body.decodeToString())) result else FetchResult.Failure("The response is not JSON")
    }

    /** The parser accepts any bare word as a literal, so an HTML error page would otherwise pass. */
    private fun isJson(text: String): Boolean {
        if (isNestedTooDeep(text)) return false
        val root = try {
            Json.parseToJsonElement(text)
        } catch (_: SerializationException) {
            return false
        }
        return root !is JsonPrimitive || root.isString || root is JsonNull ||
            root.booleanOrNull != null || root.doubleOrNull != null
    }

    suspend fun fetch(url: String, headers: Map<String, String> = emptyMap(), maxBytes: Long): FetchResult =
        runInterruptible(Dispatchers.IO) {
            // The text of an exception can repeat a header or what the server said, and so a key. None of it is passed on.
            val address = url.toHttpUrlOrNull() ?: return@runInterruptible FetchResult.Failure("Not a valid URL")
            val request = try {
                Request.Builder().url(address).header("Accept", "application/json, */*;q=0.5")
                    .apply { headers.forEach { (name, value) -> header(name, value) } }
                    .tag(OwnHeaders::class.java, OwnHeaders(address.host, headers.keys))
                    .build()
            } catch (_: IllegalArgumentException) {
                return@runInterruptible FetchResult.Failure("A header has characters that cannot be sent")
            }
            var answered = false
            try {
                client.newCall(request).execute().use { response ->
                    answered = true
                    if (!response.isSuccessful) return@use FetchResult.Failure("HTTP ${response.code}", mayPass = response.code == 429 || response.code >= 500)
                    val source = response.body.source()
                    // Asks for one byte too many: getting it means the body is over the limit.
                    if (source.request(maxBytes + 1)) FetchResult.Failure("The response is over ${maxBytes / 1024} KB")
                    else FetchResult.Success(source.readByteArray())
                }
            } catch (e: IOException) {
                val host = address.host
                when {
                    answered -> FetchResult.Failure("The connection to $host was lost")
                    e is ProtocolException -> FetchResult.Failure("The answer from $host could not be read")
                    e is SSLHandshakeException || e is SSLPeerUnverifiedException ->
                        FetchResult.Failure("There is no secure connection to $host")
                    e is UnknownHostException -> FetchResult.Failure("Could not find $host", mayPass = true)
                    e is InterruptedIOException -> FetchResult.Failure("$host took too long to answer", mayPass = true)
                    else -> FetchResult.Failure("Could not connect to $host", mayPass = true)
                }
            }
        }

    companion object {
        /** Responses are cached in SQLite, where a row has to stay well below 2 MB. */
        const val MAX_JSON_BYTES = 512 * 1024L
        const val MAX_FEED_BYTES = 4 * 1024 * 1024L
        const val MAX_IMAGE_BYTES = 12 * 1024 * 1024L
    }
}
