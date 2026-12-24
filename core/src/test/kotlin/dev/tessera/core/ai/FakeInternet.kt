package dev.tessera.core.ai

import kotlinx.serialization.json.JsonElement
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** Answers for every host. The code under test uses the real addresses, which are written down before a request is led here. */
internal class FakeInternet : AutoCloseable {
    val server = MockWebServer().apply { start() }
    val addresses = CopyOnWriteArrayList<String>()

    val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        addresses += request.url.toString()
        val local = request.url.newBuilder().scheme("http").host(server.hostName).port(server.port).build()
        chain.proceed(request.newBuilder().url(local).build())
    }.build()

    fun answer(body: String, code: Int = 200, vararg headers: Pair<String, String>) = server.enqueue(response(body, code, *headers))

    fun request(): RecordedRequest = server.takeRequest(5, TimeUnit.SECONDS) ?: error("Nothing was sent")

    override fun close() = server.close()

    companion object {
        fun response(body: String, code: Int = 200, vararg headers: Pair<String, String>) =
            MockResponse.Builder().code(code).body(body).apply { headers.forEach { (name, value) -> addHeader(name, value) } }.build()
    }
}

internal val RecordedRequest.text: String get() = body?.utf8().orEmpty()
internal val RecordedRequest.json: JsonElement? get() = parseOrNull(text)
