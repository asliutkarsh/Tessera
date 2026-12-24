package dev.tessera.core

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RestFetcherTest {
    private val server = MockWebServer()
    private val other = MockWebServer()
    private val fetcher = RestFetcher()

    @Before fun start() { server.start(); other.start() }
    @After fun stop() { server.close(); other.close() }

    private fun respond(code: Int = 200, body: String = "", vararg headers: Pair<String, String>) =
        MockResponse.Builder().code(code).body(body).apply { headers.forEach { (k, v) -> addHeader(k, v) } }.build()

    @Test fun sendsHeadersAndReturnsTheBody() = runTest {
        server.enqueue(respond(body = """{"a":1}"""))
        val result = fetcher.fetchJson(RestSource(server.url("/x").toString(), mapOf("X-Api-Key" to "k", "Accept" to "text/json")))
        assertEquals("""{"a":1}""", (result as FetchResult.Success).body.decodeToString())
        val request = server.takeRequest()
        assertEquals("k", request.headers["X-Api-Key"])
        assertEquals(listOf("text/json"), request.headers.values("Accept"))
    }

    @Test fun explainsFailures() = runTest {
        server.enqueue(respond(code = 503))
        assertEquals(FetchResult.Failure("HTTP 503"), fetcher.fetchJson(RestSource(server.url("/").toString())))
        server.enqueue(respond(body = "<html>"))
        assertEquals(FetchResult.Failure("The response is not JSON"), fetcher.fetchJson(RestSource(server.url("/").toString())))
        server.enqueue(respond(body = "\"" + "x".repeat(600 * 1024) + "\""))
        assertEquals(FetchResult.Failure("The response is over 512 KB"), fetcher.fetchJson(RestSource(server.url("/").toString())))
        assertTrue(fetcher.fetchJson(RestSource("nonsense")) is FetchResult.Failure)
    }

    @Test fun doesNotCarryHeadersToAnotherHost() = runTest {
        // Same machine, different name, so OkHttp sees a different host.
        val elsewhere = other.url("/y").newBuilder().host(if (server.hostName == "localhost") "127.0.0.1" else "localhost").build()
        server.enqueue(respond(302, "", "Location" to elsewhere.toString()))
        other.enqueue(respond(body = "{}"))
        val result = fetcher.fetchJson(RestSource(server.url("/x").toString(), mapOf("X-Api-Key" to "k")))
        assertTrue("$result", result is FetchResult.Success)
        assertEquals("k", server.takeRequest().headers["X-Api-Key"])
        assertNull(other.takeRequest().headers["X-Api-Key"])
    }

    @Test fun keepsHeadersOnTheSameHost() = runTest {
        server.enqueue(respond(302, "", "Location" to "/moved"))
        server.enqueue(respond(body = "{}"))
        fetcher.fetchJson(RestSource(server.url("/x").toString(), mapOf("X-Api-Key" to "k")))
        server.takeRequest()
        assertEquals("k", server.takeRequest().headers["X-Api-Key"])
    }
}
