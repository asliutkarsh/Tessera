package dev.tessera.core

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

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
        assertEquals(FetchResult.Failure("HTTP 503", mayPass = true), fetcher.fetchJson(RestSource(server.url("/").toString())))
        server.enqueue(respond(body = "<html>"))
        assertEquals(FetchResult.Failure("The response is not JSON"), fetcher.fetchJson(RestSource(server.url("/").toString())))
        server.enqueue(respond(body = "[".repeat(100_000) + "]".repeat(100_000)))
        assertEquals("the parser would overflow the stack", FetchResult.Failure("The response is not JSON"), fetcher.fetchJson(RestSource(server.url("/").toString())))
        server.enqueue(respond(body = """["${"\\\"[".repeat(500)}"]"""))
        assertTrue("brackets in a text do not count", fetcher.fetchJson(RestSource(server.url("/").toString())) is FetchResult.Success)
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

    private suspend fun failure(url: String, fetcher: RestFetcher = this.fetcher) = fetcher.fetchJson(RestSource(url, mapOf("X-Api-Key" to "s3cret")))

    @Test fun tellsAServerThatFailsFromNoServerAtAll() = runTest {
        val gone = MockWebServer().apply { start() }
        val address = gone.url("/")
        gone.close()
        assertEquals(FetchResult.Failure("Could not connect to ${address.host}", mayPass = true), failure(address.toString()))

        fun failingWith(error: () -> IOException) = RestFetcher(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).dns { throw error() }.build())
        assertEquals(FetchResult.Failure("Could not find a.example", mayPass = true), failure("https://a.example", failingWith { UnknownHostException("a.example") }))
        assertEquals(FetchResult.Failure("a.example took too long to answer", mayPass = true), failure("https://a.example", failingWith { SocketTimeoutException("s3cret") }))
        assertEquals(FetchResult.Failure("There is no secure connection to a.example"), failure("https://a.example", failingWith { SSLHandshakeException("s3cret") }))

        server.enqueue(MockResponse.Builder().body("x".repeat(100_000)).onResponseBody(SocketEffect.ShutdownConnection).build())
        assertEquals(FetchResult.Failure("The connection to ${server.hostName} was lost"), failure(server.url("/").toString()))
    }

    @Test fun neverRepeatsWhatTheServerSaid() = runTest {
        server.enqueue(MockResponse.Builder().status("HTTP/1.1 401 s3cret is wrong").body("s3cret").build())
        assertEquals(FetchResult.Failure("HTTP 401"), failure(server.url("/").toString()))
        server.enqueue(MockResponse.Builder().status("s3cret").build())
        assertEquals(FetchResult.Failure("The answer from ${server.hostName} could not be read"), failure(server.url("/").toString()))
        val bad = fetcher.fetchJson(RestSource(server.url("/").toString(), mapOf("X-Api-Key" to "s3cret\n")))
        assertEquals(FetchResult.Failure("A header has characters that cannot be sent"), bad)
    }

    @Test fun doesNotCarryAKeyInTheAddressToAnotherHost() = runTest {
        val elsewhere = other.url("/y").newBuilder().host(if (server.hostName == "localhost") "127.0.0.1" else "localhost").build()
        server.enqueue(respond(302, "", "Location" to elsewhere.toString()))
        other.enqueue(respond(body = "{}"))
        fetcher.fetchJson(RestSource(server.url("/x?key=s3cret").toString()))
        val request = other.takeRequest()
        assertEquals("/y", request.target)
        assertTrue(request.headers.none { "s3cret" in it.second })
    }
}
