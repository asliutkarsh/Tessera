package dev.tessera.core.ai

import dev.tessera.core.ai.ChatGptSignIn.State
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.Socket
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

class ChatGptSignInTest {
    private val internet = FakeInternet()
    private val signIn = ChatGptSignIn(internet.client, "Tessera", RETURN_LINK)
    private val openAi = FakeOpenAi()
    private val browser = OkHttpClient()

    @Before fun start() { internet.server.dispatcher = openAi }
    @After fun stop() = internet.close()

    /** What OpenAI's servers would do. Each test changes the part it is about. */
    private inner class FakeOpenAi : Dispatcher() {
        val published: KeyPair = rsa()
        var signer: KeyPair = published
        var claims: Map<String, Any> = emptyMap()
        var algorithm = "RS256"
        var scope = "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct"
        var revocation = "https://auth.openai.com/api/accounts/oauth/revoke"
        val revocationStatus = ArrayDeque<Int>()
        lateinit var nonce: String
        val forms = CopyOnWriteArrayList<Map<String, String>>()

        override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
            "/.well-known/openid-configuration" -> FakeInternet.response(
                """{"issuer":"https://auth.openai.com","jwks_uri":"https://auth.openai.com/keys.json","revocation_endpoint":"$revocation"}""",
            )
            "/keys.json" -> FakeInternet.response(keys())
            "/api/accounts/oauth/token" -> {
                forms += request.form()
                FakeInternet.response(
                    buildJsonObject {
                        put("access_token", "access-1")
                        put("refresh_token", "refresh-1")
                        put("id_token", idToken())
                        put("token_type", "Bearer")
                        put("expires_in", 3600)
                        put("scope", scope)
                    }.toString(),
                )
            }
            "/api/accounts/oauth/revoke" -> {
                forms += request.form()
                FakeInternet.response("", revocationStatus.removeFirstOrNull() ?: 200)
            }
            else -> FakeInternet.response("", 404)
        }

        private fun RecordedRequest.form() = "http://x/?$text".toHttpUrl().let { url -> url.queryParameterNames.associateWith { url.queryParameter(it)!! } }

        private fun keys() = buildJsonObject {
            putJsonArray("keys") {
                // Another key, as while keys are being changed.
                listOf("old" to rsa(), "current" to published).forEach { (id, pair) ->
                    val key = pair.public as RSAPublicKey
                    addJsonObject {
                        put("kty", "RSA")
                        put("use", "sig")
                        put("kid", id)
                        put("n", base64(key.modulus.toByteArray()))
                        put("e", base64(key.publicExponent.toByteArray()))
                    }
                }
            }
        }.toString()

        private fun idToken(): String {
            val header = """{"alg":"$algorithm","kid":"current"}"""
            val body = buildJsonObject {
                val now = System.currentTimeMillis() / 1000
                val all = mapOf(
                    "iss" to "https://auth.openai.com", "aud" to "issued-client", "sub" to "user-1", "email" to "ada@example.com",
                    "nonce" to nonce, "iat" to now, "exp" to now + 3600,
                ) + claims
                all.forEach { (name, value) -> if (value is Number) put(name, value) else put(name, value.toString()) }
            }
            val signed = base64(header.toByteArray()) + "." + base64(body.toString().toByteArray())
            val signature = Signature.getInstance("SHA256withRSA").run {
                initSign(signer.private)
                update(signed.toByteArray())
                sign()
            }
            return signed + "." + base64(signature)
        }
    }

    /** Opens the sign-in, lets [visit] be the browser, and returns the last state. */
    private fun signIn(previous: ChatGptSession? = null, visit: (HttpUrl) -> Unit = ::allow): State = runBlocking {
        withTimeout(20_000) {
            signIn.start(HOST_ID, previous).first { state ->
                if (state is State.OpenBrowser) {
                    val url = state.url.toHttpUrl()
                    openAi.nonce = url.queryParameter("nonce")!!
                    visit(url)
                }
                state !is State.OpenBrowser
            }
        }
    }

    private fun allow(url: HttpUrl) {
        open(url.callback("code" to "code-1", "state" to url["state"], "client_id" to "issued-client"))
    }

    private operator fun HttpUrl.get(name: String) = queryParameter(name)

    private fun HttpUrl.callback(vararg parameters: Pair<String, String?>): HttpUrl =
        this["redirect_uri"]!!.toHttpUrl().newBuilder().apply { parameters.forEach { (name, value) -> addQueryParameter(name, value) } }.build()

    private fun open(url: HttpUrl): Pair<Int, String> =
        browser.newCall(Request.Builder().url(url).build()).execute().use { it.code to it.body.string() }

    private fun assertFails(expected: String, state: State) {
        assertTrue("$state", state is State.Failed && expected in state.message)
    }

    @Test fun `a first sign-in registers the app and checks who signed in`() {
        lateinit var url: HttpUrl
        lateinit var page: String
        val state = signIn {
            url = it
            page = open(it.callback("code" to "code-1", "state" to it["state"], "client_id" to "issued-client")).second
        }
        val session = (state as State.Done).session

        assertEquals("https://auth.openai.com/api/accounts/authorize", url.newBuilder().query(null).build().toString())
        assertEquals("dynamic_agent_client", url["client_id"])
        assertEquals("Tessera", url["agent_name_hint"])
        assertEquals(HOST_ID, url["ext_agent_host_id"])
        assertEquals("openid profile email offline_access resource.invoke chatgpt.tokens.use.direct", url["scope"])
        assertTrue(url["redirect_uri"]!!.matches(Regex("http://127\\.0\\.0\\.1:\\d+/auth/callback")))

        val exchange = openAi.forms.single()
        assertEquals("authorization_code", exchange["grant_type"])
        assertEquals("issued-client", exchange["client_id"])
        assertEquals("code-1", exchange["code"])
        assertEquals(url["redirect_uri"], exchange["redirect_uri"])
        assertEquals("https://api.openai.com/v1", exchange["resource"])
        assertEquals("S256", url["code_challenge_method"])
        assertEquals(url["code_challenge"], base64(MessageDigest.getInstance("SHA-256").digest(exchange["code_verifier"]!!.toByteArray())))

        assertEquals("ada@example.com", session.email)
        assertEquals("issued-client", session.clientId)
        assertEquals("user-1", session.subject)
        assertEquals("access-1", session.accessToken)
        assertEquals("refresh-1", session.refreshToken)

        assertTrue(page, "You can go back to Tessera" in page && "<a href=\"tessera://signed-in?a=1&amp;b=&quot;2&quot;\">Back to Tessera</a>" in page)
        assertFalse(page, "code-1" in page || url["state"]!! in page || "http-equiv" in page)
    }

    @Test fun `signing in again uses the registration that was issued`() {
        val previous = ChatGptSession("ada@example.com", "issued-client", "user-1", idToken = "old-id-token")
        lateinit var url: HttpUrl
        val state = signIn(previous) {
            url = it
            open(it.callback("code" to "code-2", "state" to it["state"]))
        }
        assertEquals("issued-client", (state as State.Done).session.clientId)
        assertEquals("issued-client", url["client_id"])
        assertEquals("old-id-token", url["id_token_hint"])
        assertNull(url["agent_name_hint"])

        openAi.claims = mapOf("sub" to "user-2")
        assertFails("Choose \"Use a different account\" in settings", signIn(previous))
    }

    @Test fun `only the browser that belongs to this sign-in is listened to`() {
        val state = signIn { url ->
            val (wrongStatus, wrongPage) = open(url.callback("code" to "stolen", "state" to "wrong", "client_id" to "other"))
            assertEquals(400, wrongStatus)
            assertTrue(wrongPage, "Back to Tessera" in wrongPage && "stolen" !in wrongPage)
            assertEquals(400, open(url.callback("error" to "access_denied")).first)
            val (iconStatus, iconPage) = open(url["redirect_uri"]!!.toHttpUrl().resolve("/favicon.ico")!!)
            assertEquals(404, iconStatus)
            assertFalse("Back to Tessera" in iconPage)
            Socket("127.0.0.1", url["redirect_uri"]!!.toHttpUrl().port).use { it.getOutputStream().write("nonsense\r\n\r\n".toByteArray()) }
            allow(url)
        }
        assertTrue("$state", state is State.Done)
        assertEquals("code-1", openAi.forms.single()["code"])
    }

    @Test fun `saying no in the browser ends the sign-in`() {
        lateinit var page: String
        val state = signIn { page = open(it.callback("error" to "access_denied", "state" to it["state"])).second }
        assertFails("not allowed in the browser", state)
        assertTrue(page, "was not connected" in page && "Back to Tessera" in page && "access_denied" !in page)
        assertTrue(openAi.forms.isEmpty())
    }

    @Test fun `an ID token that does not check out connects nothing`() {
        fun assertNotVerified(change: FakeOpenAi.() -> Unit) {
            openAi.claims = emptyMap()
            openAi.signer = openAi.published
            openAi.algorithm = "RS256"
            openAi.change()
            assertFails("could not be verified", signIn())
        }
        assertNotVerified { claims = mapOf("nonce" to "wrong") }
        assertNotVerified { signer = rsa() }
        assertNotVerified { claims = mapOf("aud" to "another-app") }
        assertNotVerified { claims = mapOf("iss" to "https://evil.example") }
        assertNotVerified { algorithm = "none" }
        openAi.algorithm = "RS256"
        openAi.claims = mapOf("exp" to System.currentTimeMillis() / 1000 - 3600)
        assertFails("expired", signIn())
    }

    @Test fun `a sign-in without the plan is of no use`() {
        openAi.scope = "openid email"
        assertFails("Sign in again and allow it", signIn())
        assertFails("Choose \"Use a different account\" in settings", signIn(ChatGptSession("ada@example.com", "issued-client", "user-1")))
    }

    @Test fun `nobody listens any more once the user gives up`() {
        val url = runBlocking { signIn.start(HOST_ID).first() as State.OpenBrowser }.url.toHttpUrl()
        assertEquals("OpenBrowser", State.OpenBrowser(url.toString()).toString())
        try {
            allow(url)
            throw AssertionError("The port is still open")
        } catch (_: IOException) {
        }
    }

    @Test fun `signing out ends the session at OpenAI and tries again when that fails`() = runBlocking {
        val session = ChatGptSession("ada@example.com", "issued-client", "user-1", accessToken = "access-1", refreshToken = "refresh-1")
        openAi.revocationStatus += 503
        assertTrue(signIn.signOut(session))
        assertEquals(2, openAi.forms.size)
        assertEquals(mapOf("token" to "refresh-1", "token_type_hint" to "refresh_token", "client_id" to "issued-client"), openAi.forms.last())
        assertTrue(signIn.signOut(session.signedOut()))
        assertEquals(2, openAi.forms.size)
    }

    @Test fun `tokens only go to OpenAI, whatever the configuration says`() = runBlocking {
        openAi.revocation = "https://auth.openai.com.evil.example/revoke"
        assertFalse(signIn.signOut(ChatGptSession("a", "issued-client", "user-1", refreshToken = "refresh-1")))
        assertTrue(internet.addresses.all { it == "https://auth.openai.com/.well-known/openid-configuration" })
    }

    private companion object {
        const val HOST_ID = "urn:uuid:6f1c0a52-0000-4000-8000-000000000001"
        const val RETURN_LINK = "tessera://signed-in?a=1&b=\"2\""

        fun rsa(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        fun base64(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
