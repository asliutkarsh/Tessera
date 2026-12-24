package dev.tessera.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface FetchResult {
    class Success(val body: ByteArray) : FetchResult
    data class Failure(val message: String) : FetchResult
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
            try {
                val builder = Request.Builder().url(url).header("Accept", "application/json, */*;q=0.5")
                headers.forEach { (name, value) -> builder.header(name, value) }
                val target = builder.build()
                val request = target.newBuilder()
                    .tag(OwnHeaders::class.java, OwnHeaders(target.url.host, headers.keys))
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use FetchResult.Failure("HTTP ${response.code}")
                    val source = response.body.source()
                    // Asks for one byte too many: getting it means the body is over the limit.
                    if (source.request(maxBytes + 1)) FetchResult.Failure("The response is over ${maxBytes / 1024} KB")
                    else FetchResult.Success(source.readByteArray())
                }
            } catch (e: IllegalArgumentException) {
                FetchResult.Failure("Not a valid request: ${e.message}")
            } catch (e: IOException) {
                FetchResult.Failure(e.message ?: "The request failed")
            }
        }

    companion object {
        /** Responses are cached in SQLite, where a row has to stay well below 2 MB. */
        const val MAX_JSON_BYTES = 512 * 1024L
        const val MAX_IMAGE_BYTES = 12 * 1024 * 1024L
    }
}
