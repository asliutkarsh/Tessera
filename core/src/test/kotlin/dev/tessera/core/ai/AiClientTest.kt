package dev.tessera.core.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

class AiClientTest {
    private val internet = FakeInternet()
    private val saved = mutableListOf<String>()
    private val client = AiClient(internet.client) { _, credential -> saved += credential }

    @After fun stop() = internet.close()

    private fun connection(provider: AiProvider, model: String = "some-model", key: String = KEY, endpoint: String = "") =
        AiConnection(provider, key, model, endpoint)

    private fun ask(connection: AiConnection) = runBlocking { client.ask(connection, "Be brief", "Hello") }

    private fun failure(connection: AiConnection): AiException {
        try {
            ask(connection)
        } catch (e: AiException) {
            return e
        }
        throw AssertionError("This should have failed")
    }

    @Test fun `OpenCode gets a chat completion from an app that says who it is`() {
        internet.answer(
            events(
                """{"choices":[{"delta":{"role":"assistant","reasoning_content":"Hmm"}}]}""",
                """{"choices":[{"delta":{"content":"Hi "}}]}""",
                """{"choices":[{"delta":{"content":"there"},"finish_reason":null}]}""",
                """{"choices":[{"delta":{},"finish_reason":"stop"}]}""",
                "[DONE]",
            ),
        )
        val seen = mutableListOf<String>()
        assertEquals("Hi there", runBlocking { client.ask(connection(AiProvider.OPENCODE, "glm-5.3"), "Be brief", "Hello") { seen += it } })
        assertEquals("the user can watch it being written", listOf("Hi ", "Hi there"), seen)

        val request = internet.request()
        assertEquals("https://opencode.ai/inference/openai/v1/chat/completions", internet.addresses.single())
        assertEquals("Bearer $KEY", request.headers["Authorization"])
        assertEquals("tessera/0.3", request.headers["User-Agent"])
        assertTrue(request.headers["x-opencode-session"]!!.isNotBlank())
        assertEquals(
            """{"model":"glm-5.3","messages":[{"role":"system","content":"Be brief"},{"role":"user","content":"Hello"}],"stream":true}""",
            request.text,
        )
    }

    @Test fun `OpenCode Go has its own address`() {
        internet.answer(events(CHAT))
        ask(connection(AiProvider.OPENCODE_GO))
        assertEquals("https://opencode.ai/inference/go/openai/v1/chat/completions", internet.addresses.single())
    }

    @Test fun `a free OpenCode model is refused with a way to go on`() {
        internet.answer("""{"type":"error","error":{"type":"ModelError","message":"Free models are only available in OpenCode"}}""", 403)
        val message = failure(connection(AiProvider.OPENCODE)).message!!
        assertTrue(message, "free models only work inside OpenCode" in message && "copy the request" in message)
    }

    @Test fun `OpenCode lists leave out what does not write text, is free, or trains on prompts`() = runBlocking {
        internet.answer(
            """{"data":[
                {"id":"old","name":"Old","type":"chat","release_date":"2026-01-01","cost":{"text":{"input":{"price":0.5},"output":{"price":2}}}},
                {"id":"new","name":"New","type":"chat","release_date":"2026-12-01","cost":{"text":{"input":{"price":2},"output":{"price":10}}}},
                {"id":"free","name":"Free","type":"chat","release_date":"2026-12-02","cost":{"text":{"input":{"price":0},"output":{"price":0}}}},
                {"id":"pictures","name":"Pictures","type":"image","release_date":"2026-12-02"}
            ]}""",
        )
        assertEquals(
            listOf(
                AiModel("new", "New", "$2 in, $10 out per million tokens"),
                AiModel("old", "Old", "$0.5 in, $2 out per million tokens"),
            ),
            client.models(connection(AiProvider.OPENCODE)),
        )
        internet.answer(
            """{"data":[
                {"id":"a","name":"A","type":"chat","go":{"training":false,"limited_regions":true}},
                {"id":"b","name":"B","type":"chat","go":{"training":true,"limited_regions":false}}
            ]}""",
        )
        assertEquals(listOf(AiModel("a", "A", "Not available in every country")), client.models(connection(AiProvider.OPENCODE_GO)))
        assertEquals(listOf("https://opencode.ai/inference/v1/models", "https://opencode.ai/inference/go/v1/models"), internet.addresses)
    }

    @Test fun `Gemini gets the key in a header, and its thoughts are skipped`() {
        internet.answer(
            events(
                """{"candidates":[{"content":{"parts":[{"text":"Hmm","thought":true},{"text":"Hi "}]}}]}""",
                """{"candidates":[{"content":{"parts":[{"text":"there"}]},"finishReason":"STOP"}]}""",
            ),
        )
        assertEquals("Hi there", ask(connection(AiProvider.GEMINI, "models/gemini-flash-latest")))
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:streamGenerateContent?alt=sse", internet.addresses.single())
        val request = internet.request()
        assertEquals(KEY, request.headers["x-goog-api-key"])
        assertEquals(
            """{"systemInstruction":{"parts":[{"text":"Be brief"}]},"contents":[{"role":"user","parts":[{"text":"Hello"}]}]}""",
            request.text,
        )
    }

    @Test fun `Gemini can block a prompt, or say that a key is wrong with status 400`() {
        internet.answer(events("""{"promptFeedback":{"blockReason":"SAFETY"}}"""))
        assertTrue("declined" in failure(connection(AiProvider.GEMINI)).message!!)
        internet.answer(
            """{"error":{"code":400,"message":"API key not valid.","status":"INVALID_ARGUMENT","details":[{"reason":"API_KEY_INVALID"}]}}""", 400,
        )
        val wrongKey = failure(connection(AiProvider.GEMINI))
        assertTrue(wrongKey.message!!, "did not accept the key" in wrongKey.message!!)
        assertEquals("https://aistudio.google.com/apikey", wrongKey.link)
    }

    @Test fun `only Gemini models that write text are listed, with moving names first`() = runBlocking {
        internet.answer(
            """{"models":[
                {"name":"models/gemini-4-carbon","displayName":"Gemini 4 Carbon","supportedGenerationMethods":["generateContent"]},
                {"name":"models/gemini-4-image","displayName":"Pictures","supportedGenerationMethods":["generateContent"]},
                {"name":"models/embed","displayName":"Embed","supportedGenerationMethods":["embedContent"]},
                {"name":"models/gemini-flash-latest","displayName":"Gemini Flash Latest","supportedGenerationMethods":["generateContent"]}
            ]}""",
        )
        assertEquals(listOf("gemini-flash-latest", "gemini-4-carbon"), client.models(connection(AiProvider.GEMINI)).map { it.id })
    }

    @Test fun `Claude may hand over to another model where that is supported`() {
        val answer = claude("Hi")
        internet.answer(answer)
        assertEquals("Hi", ask(connection(AiProvider.ANTHROPIC, "claude-opus-5-6")))
        val opus = internet.request()
        assertEquals("https://api.anthropic.com/v1/messages", internet.addresses.single())
        assertEquals(KEY, opus.headers["x-api-key"])
        assertEquals("2026-10-21", opus.headers["anthropic-version"])
        assertEquals("server-side-fallback-2026-07-01", opus.headers["anthropic-beta"])
        assertEquals(
            """{"model":"claude-opus-5-6","max_tokens":48000,"system":"Be brief","messages":[{"role":"user","content":"Hello"}],"fallbacks":"default","stream":true}""",
            opus.text,
        )
        internet.answer(answer)
        ask(connection(AiProvider.ANTHROPIC, "claude-haiku-5-5"))
        val haiku = internet.request()
        assertNull(haiku.headers["anthropic-beta"])
        assertNull(haiku.json.at("fallbacks"))
    }

    @Test fun `half a text from Claude is not an answer`() {
        internet.answer(claude("{ ", stop = "refusal"))
        assertTrue("declined" in failure(connection(AiProvider.ANTHROPIC)).message!!)
        internet.answer(claude("{ ", stop = "max_tokens"))
        assertTrue("too long" in failure(connection(AiProvider.ANTHROPIC)).message!!)
        internet.answer(claude("{ ").substringBefore("event: x\ndata: {\"type\":\"message_delta\""))
        assertTrue("before the answer was complete" in failure(connection(AiProvider.ANTHROPIC)).message!!)
        internet.answer(events("""{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}"""))
        assertTrue("not available right now" in failure(connection(AiProvider.ANTHROPIC)).message!!)
    }

    @Test fun `Azure works with any address from the portal`() {
        val pasted = listOf(
            "https://acme.openai.azure.com/openai/deployments/x/chat/completions?api-version=2025-01-01",
            " acme.openai.azure.com ",
            "https://acme.openai.azure.com/openai/v1/",
            "https://acme.cognitiveservices.azure.com/",
        )
        for (endpoint in pasted) {
            internet.answer(events(CHAT))
            assertEquals("Hi", ask(connection(AiProvider.AZURE, "my-deployment", endpoint = endpoint)))
            assertEquals("https://acme.openai.azure.com/openai/v1/chat/completions", internet.addresses.last())
            assertEquals(KEY, internet.request().headers["api-key"])
        }
        internet.answer(claude("Hi"))
        ask(connection(AiProvider.AZURE, "claude-opus-5-6", endpoint = "https://acme.services.ai.azure.com/anthropic/v1/messages"))
        assertEquals("https://acme.services.ai.azure.com/anthropic/v1/messages", internet.addresses.last())
        val claude = internet.request()
        assertEquals(KEY, claude.headers["x-api-key"])
        assertEquals("2023-06-01", claude.headers["anthropic-version"])
        assertNull(claude.json.at("fallbacks"))
    }

    @Test fun `a key never goes to an address that is not Azure's`() {
        val wrong = listOf(
            "", "http://acme.openai.azure.com", "https://acme.openai.azure.com.evil.example", "https://openai.azure.com.evil.example/acme.openai.azure.com",
            "https://evil.example/?x=.openai.azure.com", "https://acme.openai.azure.com@evil.example", "https://acmeopenai.azure.com",
        )
        wrong.forEach { assertTrue(it, "Paste the address" in failure(connection(AiProvider.AZURE, endpoint = it)).message!!) }
        assertEquals(0, internet.server.requestCount)
    }

    @Test fun `OpenAI streams an answer, and only the fields a ChatGPT plan allows are sent`() {
        internet.answer(
            events(
                """{"type":"response.created"}""",
                """{"type":"response.reasoning_summary_text.delta","delta":"Hmm"}""",
                """{"type":"response.output_text.delta","delta":"Hi "}""",
                """{"type":"response.output_text.delta","delta":"there"}""",
                """{"type":"response.completed","response":{"status":"completed"}}""",
            ),
        )
        assertEquals("Hi there", ask(connection(AiProvider.OPENAI, "gpt-6.2-sol")))
        assertEquals("https://api.openai.com/v1/responses", internet.addresses.single())
        assertEquals(
            """{"model":"gpt-6.2-sol","instructions":"Be brief","input":[{"role":"user","content":"Hello"}],"store":false,"stream":true}""",
            internet.request().text,
        )
    }

    @Test fun `a stream that does not complete is not an answer`() {
        val delta = """{"type":"response.output_text.delta","delta":"Hi"}"""
        fun messageFor(vararg last: String): String {
            internet.answer(events(delta, *last))
            return failure(connection(AiProvider.OPENAI)).message!!
        }
        assertTrue("before the answer was complete" in messageFor())
        assertTrue("too long" in messageFor("""{"type":"response.incomplete","response":{"incomplete_details":{"reason":"max_output_tokens"}}}"""))
        assertTrue("reached a limit" in messageFor("""{"type":"response.failed","response":{"error":{"code":"rate_limit_exceeded","message":"Slow down"}}}"""))
        assertTrue("no credit" in messageFor("""{"type":"error","code":"insufficient_quota","message":"You exceeded your quota"}"""))
    }

    @Test fun `OpenAI's two lists have different shapes`() = runBlocking {
        internet.answer(
            """{"data":[{"id":"gpt-6-sol","created":1},{"id":"gpt-6.2-sol","created":3},{"id":"gpt-6.2-sol-2026-11-17","created":3},
                {"id":"gpt-image-3","created":4},{"id":"text-embedding-3-large","created":5}]}""",
        )
        assertEquals(listOf("gpt-6.2-sol", "gpt-6-sol"), client.models(connection(AiProvider.OPENAI)).map { it.id })
        internet.answer(
            """{"models":[{"slug":"gpt-6.2-sol","display_name":"GPT-6.2 Sol","visibility":"list"},{"slug":"hidden","display_name":"Hidden","visibility":"hide"}]}""",
        )
        assertEquals(listOf(AiModel("gpt-6.2-sol", "GPT-6.2 Sol")), client.models(connection(AiProvider.CHATGPT, key = session().encode())))
    }

    @Test fun `a ChatGPT usage limit links to the usage page`() {
        internet.answer("""{"error":{"code":"subscription_sharing_usage_limit_exceeded","message":"Limit"}}""", 429)
        val limit = failure(connection(AiProvider.CHATGPT, key = session().encode()))
        assertEquals("https://chatgpt.com/settings/usage", limit.link)
        assertEquals("Bearer access-1", internet.request().headers["Authorization"])
    }

    @Test fun `failures are told in plain words without the key`() {
        fun messageFor(status: Int, body: String): String {
            internet.answer(body, status)
            return failure(connection(AiProvider.ANTHROPIC)).message!!.also { assertFalse(it, KEY in it) }
        }
        assertTrue("did not accept the key" in messageFor(401, """{"error":{"type":"authentication_error","message":"bad key $KEY"}}"""))
        assertTrue("no credit" in messageFor(402, """{"error":{"type":"billing_error","message":"Pay"}}"""))
        assertTrue("no model called \"some-model\"" in messageFor(404, """{"error":{"type":"not_found_error","message":"model"}}"""))
        assertTrue("more than the model can read" in messageFor(413, ""))
        assertTrue("reached a limit" in messageFor(429, """{"error":{"type":"rate_limit_error"}}"""))
        assertTrue("not available right now" in messageFor(529, "<html>overloaded</html>"))
        assertEquals("Anthropic could not answer (HTTP 400). The key … is odd", messageFor(400, """{"error":{"message":"The key\n $KEY is odd"}}"""))
    }

    @Test fun `a broken key is not sent and not repeated`() {
        val broken = failure(connection(AiProvider.ANTHROPIC, key = "sk-first\nsk-second"))
        assertFalse(broken.message!!, "sk-" in broken.message!!)
        assertTrue("Add a key" in failure(connection(AiProvider.ANTHROPIC, key = " ")).message!!)
        assertEquals(0, internet.server.requestCount)
        assertFalse(KEY in connection(AiProvider.ANTHROPIC).toString())
    }

    @Test fun `every provider gets a picture in its own way, before the words`() {
        val picture = byteArrayOf(-1, -40, -1, 0)
        fun sent(connection: AiConnection, answer: String): String {
            internet.answer(answer)
            assertEquals("Hi", runBlocking { client.ask(connection, "Be brief", "Hello", picture = picture) })
            return internet.request().text
        }
        val chat = """[{"role":"system","content":"Be brief"},{"role":"user","content":[{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,/9j/AA=="}},{"type":"text","text":"Hello"}]}]"""
        assertEquals("""{"model":"some-model","messages":$chat,"stream":true}""", sent(connection(AiProvider.OPENCODE), events(CHAT)))
        assertEquals("""{"model":"some-model","messages":$chat,"stream":true}""", sent(connection(AiProvider.AZURE, endpoint = "acme.openai.azure.com"), events(CHAT)))

        val claude = """[{"role":"user","content":[{"type":"image","source":{"type":"base64","media_type":"image/jpeg","data":"/9j/AA=="}},{"type":"text","text":"Hello"}]}]"""
        assertEquals(
            """{"model":"claude-opus-5-6","max_tokens":48000,"system":"Be brief","messages":$claude,"fallbacks":"default","stream":true}""",
            sent(connection(AiProvider.ANTHROPIC, "claude-opus-5-6"), claude("Hi")),
        )
        assertTrue(claude in sent(connection(AiProvider.AZURE, endpoint = "https://acme.services.ai.azure.com/anthropic"), claude("Hi")))

        val response = events("""{"type":"response.output_text.delta","delta":"Hi"}""", """{"type":"response.completed"}""")
        val input = """[{"role":"user","content":[{"type":"input_image","image_url":"data:image/jpeg;base64,/9j/AA=="},{"type":"input_text","text":"Hello"}]}]"""
        val openAi = """{"model":"some-model","instructions":"Be brief","input":$input,"store":false,"stream":true}"""
        assertEquals(openAi, sent(connection(AiProvider.OPENAI), response))
        assertEquals(openAi, sent(connection(AiProvider.CHATGPT, key = session().encode()), response))

        assertEquals(
            """{"systemInstruction":{"parts":[{"text":"Be brief"}]},"contents":[{"role":"user","parts":[{"inlineData":{"mimeType":"image/jpeg","data":"/9j/AA=="}},{"text":"Hello"}]}]}""",
            sent(connection(AiProvider.GEMINI), events("""{"candidates":[{"content":{"parts":[{"text":"Hi"}]},"finishReason":"STOP"}]}""")),
        )
    }

    @Test fun `a model that cannot look at pictures is recognised, however its provider says so`() {
        fun messageFor(message: String, status: Int = 400, more: String = "", provider: AiProvider = AiProvider.OPENCODE): String {
            internet.answer("""{"error":{"message":${JsonPrimitive(message)}$more}}""", status)
            return failure(connection(provider, key = if (provider == AiProvider.CHATGPT) session().encode() else KEY)).message!!
        }
        val cannot = "This model cannot look at pictures. Pick another one in the settings."
        listOf(
            "Invalid content type. image_url is only supported by certain models.",
            "'claude-haiku-3-5' does not support image input.",
            "Image input modality is not enabled for models/gemma-3",
            "The model glm-5.3 doesn't support images",
            "Failed to deserialize the JSON body into the target type: messages[1]: unknown variant `image_url`, expected `text` at line 1 column 9",
            "Input should be a valid string: messages.1.content must be a string",
            "At most 0 image(s) may be provided in one request.",
            "some-model is not a multimodal model",
            "Invalid value: 'input_image'. Supported values are: 'input_text'.",
        ).forEach { assertEquals(it, cannot, messageFor(it)) }
        assertEquals(cannot, messageFor("No endpoints found that support image input", 404))
        assertEquals(cannot, messageFor("Unsupported capability", more = ""","code":"subscription_sharing_unsupported_capability","param":"input[0].content[0].image_url"""", provider = AiProvider.CHATGPT))

        internet.answer(events("""{"error":{"message":"This model does not support images"}}"""))
        assertEquals("also in the middle of a stream", cannot, failure(connection(AiProvider.OPENCODE)).message)

        internet.answer("""{"error":{"message":"The model `gpt-image-2` is not supported with this API."}}""", 400)
        assertTrue("could not answer" in failure(connection(AiProvider.OPENAI, "gpt-image-2")).message!!)
        assertTrue("other mistakes keep their own words", "could not answer" in messageFor("Unrecognized request argument supplied: fallbacks"))
        assertTrue("did not accept the key" in messageFor("Images are not supported without a key", 401))
        assertTrue("no model called" in messageFor("The model `some-model` does not exist", 404))
    }

    @Test fun `OpenCode says which models take pictures`() = runBlocking {
        val list = """{"data":[
            {"id":"words","type":"chat","modalities":{"input":["text"]}},
            {"id":"pictures","type":"chat","modalities":{"input":["text","image/jpeg"]}},
            {"id":"unknown","type":"chat"}
        ]}"""
        internet.answer(list)
        assertEquals(
            listOf(AiModel("words", "words", "Cannot look at pictures", canLook = false), AiModel("pictures", "pictures", canLook = true), AiModel("unknown", "unknown")),
            client.models(connection(AiProvider.OPENCODE)),
        )
        internet.answer(list)
        assertEquals(false, client.canLook(connection(AiProvider.OPENCODE_GO, "words")))
        internet.answer("", 500)
        assertNull("then the request itself has to show it", client.canLook(connection(AiProvider.OPENCODE, "words")))
        assertNull(client.canLook(connection(AiProvider.GEMINI)))
        assertEquals("only where the list says it", 3, internet.addresses.size)
    }

    @Test fun `redirects are not followed, because the key would go along`() {
        internet.answer("", 307, "Location" to "https://evil.example/")
        failure(connection(AiProvider.ANTHROPIC))
        assertEquals(1, internet.addresses.size)
    }

    @Test fun `no connection is not the user's fault`() {
        val offline = AiClient(OkHttpClient.Builder().addInterceptor { throw UnknownHostException("api.anthropic.com") }.build())
        try {
            runBlocking { offline.ask(connection(AiProvider.ANTHROPIC), "", "") }
            fail()
        } catch (e: AiException) {
            assertEquals("Anthropic cannot be reached. Check your internet connection.", e.message)
        }
    }

    @Test fun `cancelling stops the request`() = runBlocking {
        internet.server.enqueue(MockResponse.Builder().body("{}").headersDelay(1, TimeUnit.MINUTES).build())
        val failed = CompletableDeferred<Throwable>()
        val asking = launch(Dispatchers.IO) {
            try {
                client.ask(connection(AiProvider.ANTHROPIC), "", "")
            } catch (e: Throwable) {
                failed.complete(e)
                throw e
            }
        }
        internet.request()
        withTimeout(5_000) { asking.cancelAndJoin() }
        assertTrue(failed.await() is CancellationException)
        withTimeout(5_000) { while (internet.client.dispatcher.runningCallsCount() > 0) delay(10) }
    }

    @Test fun `an ending ChatGPT session is refreshed once and saved before it is used`() = runBlocking {
        val old = session(expiresIn = 60_000)
        internet.answer("""{"access_token":"access-2","refresh_token":"refresh-2","expires_in":3600}""")
        val completed = events("""{"type":"response.output_text.delta","delta":"Hi"}""", """{"type":"response.completed"}""")
        repeat(3) { internet.answer(completed) }

        val connection = connection(AiProvider.CHATGPT, key = old.encode())
        List(2) { async(Dispatchers.IO) { client.ask(connection, "", "") } }.awaitAll()
        // The caller still has the old session, whose refresh token has been used up.
        client.ask(connection, "", "")

        val refresh = internet.request()
        assertEquals("https://auth.openai.com/api/accounts/oauth/token", internet.addresses.first())
        assertEquals(
            "grant_type=refresh_token&client_id=client-1&refresh_token=refresh-1&resource=https%3A%2F%2Fapi.openai.com%2Fv1", refresh.text,
        )
        repeat(3) { assertEquals("Bearer access-2", internet.request().headers["Authorization"]) }
        val new = ChatGptSession.decode(saved.single())!!
        assertEquals("refresh-2", new.refreshToken)
        assertEquals("client-1", new.clientId)
        assertTrue(new.expiresAt > old.expiresAt)
    }

    @Test fun `a new session is not used until it could be saved`() = runBlocking {
        internet.answer("""{"access_token":"access-2","refresh_token":"refresh-2","expires_in":3600}""")
        var isFull = true
        val client = AiClient(internet.client) { _, credential -> if (isFull) error("The disk is full") else saved += credential }
        val connection = connection(AiProvider.CHATGPT, key = session(expiresIn = 0).encode())
        try {
            client.models(connection)
            fail()
        } catch (e: AiException) {
            assertTrue("could not be saved" in e.message!!)
        }
        assertEquals(1, internet.server.requestCount)

        isFull = false
        internet.answer("""{"models":[]}""")
        client.models(connection)
        assertEquals(2, internet.server.requestCount)
        assertEquals("refresh-2", ChatGptSession.decode(saved.single())!!.refreshToken)
    }

    @Test fun `an ended ChatGPT session asks for a new sign-in`() {
        internet.answer("""{"error":{"code":"refresh_token_reused","message":"refresh-1 was used"}}""", 400)
        val ended = failure(connection(AiProvider.CHATGPT, key = session(expiresIn = 0).encode()))
        assertEquals("Your ChatGPT sign-in has ended. Sign in again.", ended.message)
        assertTrue(saved.isEmpty())
    }

    @Test fun `a session survives being stored and shows no tokens`() {
        val session = session()
        assertEquals(session, ChatGptSession.decode(session.encode()))
        assertEquals("ChatGptSession(ada@example.com)", session.toString())
        assertNull(session.signedOut().refreshToken)
        assertEquals("client-1", session.signedOut().clientId)
        assertNull(ChatGptSession.decode("sk-123"))
        assertNotNull(AiClient.defaultModel(AiProvider.CHATGPT))
    }

    private fun session(expiresIn: Long = 3_600_000) = ChatGptSession(
        email = "ada@example.com", clientId = "client-1", subject = "user-1", accessToken = "access-1", refreshToken = "refresh-1",
        idToken = "id-1", expiresAt = System.currentTimeMillis() + expiresIn,
    )

    private fun events(vararg data: String) = data.joinToString("") { "event: x\ndata: $it\n\n" }

    private fun claude(text: String, stop: String = "end_turn") = events(
        """{"type":"message_start","message":{"content":[]}}""",
        """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}""",
        """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"Hmm"}}""",
        """{"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}""",
        """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"$text"}}""",
        """{"type":"message_delta","delta":{"stop_reason":"$stop"}}""",
        """{"type":"message_stop"}""",
    )

    private companion object {
        const val KEY = "sk-very-secret"
        const val CHAT = """{"choices":[{"delta":{"content":"Hi"},"finish_reason":"stop"}]}"""
    }
}
