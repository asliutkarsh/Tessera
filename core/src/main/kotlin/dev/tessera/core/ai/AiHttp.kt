package dev.tessera.core.ai

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

internal class AiHttp(client: OkHttpClient) {
    private val client = client.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        // A reasoning model can think for minutes before it sends anything.
        .readTimeout(10, TimeUnit.MINUTES)
        .callTimeout(15, TimeUnit.MINUTES)
        // Stops mobile networks from dropping a connection that is quiet for that long.
        .pingInterval(30, TimeUnit.SECONDS)
        // A key is only meant for the host it is sent to.
        .followRedirects(false)
        .build()

    /**
     * Cancelling the coroutine cancels the call, also while [read] is reading. When nothing came back,
     * the reason is told in plain words, because OkHttp's own can hold addresses and header values.
     */
    suspend fun <T> send(company: String, request: Request, timeoutSeconds: Long? = null, read: (Response) -> T): T {
        val call = client.newCall(request.newBuilder().header("User-Agent", USER_AGENT).build())
        timeoutSeconds?.let { call.timeout().timeout(it, TimeUnit.SECONDS) }
        try {
            return suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
                    override fun onResponse(call: Call, response: Response) =
                        continuation.resumeWith(runCatching { response.use(read) })
                })
            }
        } catch (e: IOException) {
            throw AiException(
                when (e) {
                    is UnknownHostException, is ConnectException, is NoRouteToHostException ->
                        "$company cannot be reached. Check your internet connection."
                    is InterruptedIOException -> "$company took too long to answer. Try again, or pick a faster model."
                    else -> "The connection to $company was lost. Try again."
                },
            )
        }
    }

    companion object {
        /** OpenCode asks every app to say who it is. */
        const val USER_AGENT = "tessera/0.2"
    }
}

/** OkHttp may send a request again when a connection breaks. That could use up a refresh token, or cost the user twice. */
internal fun RequestBody.once(): RequestBody {
    val body = this
    return object : RequestBody() {
        override fun contentType() = body.contentType()
        override fun contentLength() = body.contentLength()
        override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
        override fun isOneShot() = true
    }
}

private const val MAX_ANSWER_BYTES = 8 * 1024 * 1024L

/** Null when the body is not JSON, or far larger than any answer should be. */
internal fun Response.json(): JsonElement? {
    val source = body.source()
    source.request(MAX_ANSWER_BYTES)
    return parseOrNull(source.buffer.readUtf8())
}

internal fun parseOrNull(text: String): JsonElement? = try {
    Json.parseToJsonElement(text)
} catch (_: SerializationException) {
    null
} catch (_: StackOverflowError) {
    // Lists in lists, thousands of levels deep. Only a hostile answer looks like that.
    null
}

// Answers come from outside, so each step gives null instead of failing when the shape is not the expected one.
internal fun JsonElement?.at(name: String): JsonElement? = (this as? JsonObject)?.get(name)
internal val JsonElement?.items: List<JsonElement> get() = (this as? JsonArray).orEmpty()
internal val JsonElement?.string: String? get() = (this as? JsonPrimitive)?.contentOrNull
