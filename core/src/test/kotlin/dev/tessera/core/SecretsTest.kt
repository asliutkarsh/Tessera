package dev.tessera.core

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretsTest {
    private val vault = listOf(
        Secret("github", "api.github.com", "ghp_12&3/4 5"),
        Secret("broken", "api.github.com", "ghp_1234\n"),
        Secret("accent", "api.github.com", "clé"),
    ).associateBy { it.name }

    private suspend fun resolve(url: String, vararg headers: Pair<String, String>) = Secrets.resolve(RestSource(url, mapOf(*headers)), vault::get)
    private suspend fun refusal(url: String, vararg headers: Pair<String, String>) =
        (resolve(url, *headers) as Secrets.Resolved.Refused).message.also { message ->
            vault.values.forEach { assertFalse(message, it.value.trim() in message) }
        }

    @Test fun `finds the names in a text`() {
        assertEquals(setOf("a", "b_2"), Secrets.namesIn("x {{secret.a}} {{  secret.b_2 }} {{ secret.a }} {{ \$secret.c }} {{ secret.Not }}"))
        val rest = RestSource("https://a.example/{{ secret.one }}", mapOf("X" to "Bearer {{ secret.two }}"))
        assertEquals(setOf("one", "two"), WidgetTemplate(name = "T", sources = mapOf("a" to rest), layout = TextCard("{{ secret.three }}")).secrets)
    }

    @Test fun `fills in headers as they are and addresses encoded`() = runTest {
        val ready = resolve("https://API.github.com/x?key={{ secret.github }}&b=1", "Authorization" to "token {{ secret.github }}", "Accept" to "*/*")
        ready as Secrets.Resolved.Ready
        assertEquals("https://API.github.com/x?key=ghp_12%263%2F4%205&b=1", ready.url)
        assertEquals(mapOf("Authorization" to "token ghp_12&3/4 5", "Accept" to "*/*"), ready.headers)
        assertFalse("ghp" in ready.toString())
        assertEquals(Secrets.Resolved.Ready("http://a/", emptyMap()), resolve("http://a/"))
    }

    @Test fun `a key goes to its own host only`() = runTest {
        val auth = "Authorization" to "Bearer {{ secret.github }}"
        assertEquals("The key github is for api.github.com, not evil.example", refusal("https://evil.example/", auth))
        listOf(
            "https://api.github.com.evil.example/", "https://api.github.com@evil.example/", "https://evil.example/api.github.com",
            "https://evil.example\\@api.github.com/", "https://evil.example#@api.github.com/", "https://sub.api.github.com/",
        ).forEach { assertTrue(it, refusal(it, auth).startsWith("The key github is for api.github.com, not ")) }
        assertEquals("Keys are only sent to https:// addresses", refusal("http://api.github.com/", auth))
        assertEquals("Save a key called other for api.github.com", refusal("https://api.github.com/", "X" to "{{ secret.other }}"))
    }

    @Test fun `the host of a key can be written in other ways`() = runTest {
        listOf("API.GitHub.com", " https://api.github.com/user ", "api.github.com:443").forEach { host ->
            val result = Secrets.resolve(RestSource("https://api.github.com/{{ secret.k }}")) { Secret(it, host, "1") }
            assertEquals(host, Secrets.Resolved.Ready("https://api.github.com/1", emptyMap()), result)
        }
        listOf("", "github.com", "*.github.com", "evil.example/api.github.com").forEach { host ->
            assertTrue(host, Secrets.resolve(RestSource("https://api.github.com/{{ secret.k }}")) { Secret(it, host, "1") } is Secrets.Resolved.Refused)
        }
    }

    @Test fun `a key cannot change where a request goes`() = runTest {
        listOf(
            "https://{{ secret.github }}/", "https://{{ secret.github }}.evil.example/", "https://api.github.com{{ secret.github }}/",
            "https://{{ secret.github }}@api.github.com/", "https://api.github.com:{{ secret.github }}/", "https:///{{ secret.github }}.evil.example/x",
            "{{ secret.github }}://api.github.com/", "{{ secret.github }}",
        ).forEach { assertEquals(it, "In a URL, a key can only stand after the host", refusal(it)) }
    }

    @Test fun `mistakes and unusable keys are refused in plain words`() = runTest {
        assertTrue(refusal("https://api.github.com/", "X" to "{{ secret.GitHub }}").startsWith("Write a key as {{ secret.name }}"))
        assertTrue(refusal("https://api.github.com/{{ secret.github | upper }}").startsWith("Write a key as"))
        listOf("broken", "accent").forEach { name ->
            assertEquals(
                "The key $name has a line break or a character that cannot be sent. Save it again",
                refusal("https://api.github.com/", "X" to "{{ secret.$name }}"),
            )
        }
    }
}
