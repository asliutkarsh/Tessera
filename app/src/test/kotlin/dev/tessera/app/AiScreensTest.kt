package dev.tessera.app

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import dev.tessera.app.data.AiAccounts
import dev.tessera.app.data.Sealer
import dev.tessera.app.data.TesseraDatabase
import dev.tessera.app.ui.CHATGPT_USAGE
import dev.tessera.app.ui.ai.AiViewModel
import dev.tessera.app.ui.ai.Lookup
import dev.tessera.app.ui.settings.ChatGptLogin
import dev.tessera.app.ui.settings.ProviderViewModel
import dev.tessera.core.ParseResult
import dev.tessera.core.RestFetcher
import dev.tessera.core.TemplateParser
import dev.tessera.core.ai.AiClient
import dev.tessera.core.ai.AiConnection
import dev.tessera.core.ai.AiProvider
import dev.tessera.core.ai.ChatGptSession
import dev.tessera.core.ai.ChatGptSignIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.IOException
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.spec.SecretKeySpec

/** What happens behind the AI sheet and the AI settings. Every answer is made up here, so nothing reaches the network. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AiScreensTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, TesseraDatabase::class.java).build()
    private val preferences = context.getSharedPreferences("test", 0)
    private val accounts = AiAccounts(db.accounts(), Sealer { SecretKeySpec(ByteArray(32) { 1 }, "AES") }, preferences)
    private val requests = CopyOnWriteArrayList<Request>()
    private var respond: (Request) -> Pair<Int, String> = { throw IOException("No answer") }
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        requests += chain.request()
        val (code, body) = respond(chain.request())
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("").body(body.toResponseBody()).build()
    }.build()
    private val ai = AiClient(http, accounts::saveCredential)
    private val model by lazy { AiViewModel(accounts, ai, RestFetcher(http), SavedStateHandle()) }
    private val gemini = AiConnection(AiProvider.GEMINI, "not-a-real-key", "flash")
    private val template = """{ "name": "Tea", "layout": { "type": "text", "text": "Drink tea" } }"""

    @Before fun setMain() = Dispatchers.setMain(Dispatchers.Unconfined)

    @After fun close() {
        db.close()
        Dispatchers.resetMain()
    }

    private suspend fun waitUntil(condition: () -> Boolean) = withTimeout(30_000) { while (!condition()) delay(10) }

    private fun Request.text() = Buffer().also { body?.writeTo(it) }.readUtf8()

    private fun geminiAnswer(text: String) =
        """{ "candidates": [{ "content": { "parts": [{ "text": ${kotlinx.serialization.json.JsonPrimitive(text)} }] }, "finishReason": "STOP" }] }"""

    @Test fun `without any key, a prompt goes out and the answer comes back`() {
        model.describe("Remind me to drink tea")
        assertTrue("Remind me to drink tea" in model.prompt(null))

        model.paste("I cannot help with that.", null)
        assertNull(model.answer)
        assertTrue(model.problem!!.isError)

        model.paste("Here you go:\n```json\n$template\n```\nEnjoy.", null)
        assertNull(model.problem)
        assertTrue(TemplateParser.parse(model.answer!!) is ParseResult.Valid)
        assertTrue(requests.isEmpty())
    }

    @Test fun `a key in the widget is not in the prompt, and is back after pasting`() {
        val mine = """{ "name": "Tea", "sources": { "a": { "type": "rest", "url": "https://api.example.com/tea", "headers": { "X-Key": "not-a-real-key" } } },
            "layout": { "type": "metric", "label": "Tea", "value": "{{ $.price }}" } }"""
        model.describe("Call it Chai")
        val prompt = model.prompt(mine)
        assertTrue("api.example.com" in prompt && "not-a-real-key" !in prompt)
        model.paste(mine.replace("not-a-real-key", "YOUR_VALUE").replace("\"Tea\"", "\"Chai\""), mine)
        assertTrue(model.answer!!, "not-a-real-key" in model.answer!! && "Chai" in model.answer!!)

        assertTrue(model.canHandOver(null) && model.canHandOver(mine))
        assertTrue("Its keys could not be found", !model.canHandOver(mine.dropLast(3)))
    }

    @Test fun `a suggested model that no longer exists makes way for the first of the list`() = runBlocking {
        respond = { 200 to """{ "data": [{ "id": "claude-new", "display_name": "Claude New" }] }""" }
        val page = ProviderViewModel(AiProvider.ANTHROPIC, accounts, ai)
        page.key = "not-a-real-key"
        page.loadModels()
        waitUntil { page.models != null }
        assertEquals("claude-new", page.model)

        page.model = "my-own-choice"
        page.loadModels()
        waitUntil { page.work == null }
        assertEquals("my-own-choice", page.model)
    }

    @Test fun `an answer is passed on once, and the description goes with it`() = runBlocking {
        accounts.save(gemini)
        respond = { 200 to geminiAnswer(template) }
        model.describe("Tea")
        model.write(null)
        waitUntil { model.answer != null }
        waitUntil { model.step == null }
        model.finish()
        assertNull(model.answer)
        assertEquals("", model.request)
    }

    @Test fun `a refusal shows where to sort it out and keeps the description`() = runBlocking {
        accounts.save(gemini)
        respond = { 401 to """{ "error": { "message": "API key not valid", "status": "UNAUTHENTICATED" } }""" }
        model.describe("Tea")
        model.write(null)
        waitUntil { model.problem != null && model.step == null }
        assertTrue(model.problem!!.text, "key" in model.problem!!.text)
        assertEquals(AiClient.keyPage(AiProvider.GEMINI), model.problem!!.link)
        assertEquals("Tea", model.request)
    }

    @Test fun `an address is only looked up on request, and then the model sees the response`() = runBlocking {
        accounts.save(gemini)
        model.describe("Show the price from https://api.example.com/tea?size=1, please.")
        val url = "https://api.example.com/tea?size=1"
        assertEquals(mapOf(url to null), model.addresses)
        assertTrue(requests.isEmpty())

        respond = { 404 to "" }
        model.lookUp(url)
        waitUntil { model.addresses[url] is Lookup.Failed }
        respond = { 200 to """{ "teaPrice": 4.5 }""" }
        model.lookUp(url)
        waitUntil { model.addresses[url] is Lookup.Found }
        assertTrue("teaPrice" in model.prompt(null))

        respond = { 200 to geminiAnswer(template) }
        model.write(null)
        waitUntil { model.answer != null }
        assertTrue("teaPrice" in requests.last().text())

        model.leaveOut(url)
        assertTrue("teaPrice" !in model.prompt(null))
    }

    @Test fun `cancelling stops the wait`() = runBlocking {
        accounts.save(gemini)
        respond = { Thread.sleep(3_000); 200 to geminiAnswer(template) }
        model.describe("Tea")
        model.write(null)
        assertNotNull(model.step)
        model.cancel()
        waitUntil { model.step == null }
        assertNull(model.answer)
        assertNull(model.problem)
    }

    @Test fun `a typed key is tested, then saved, and never shown again`() = runBlocking {
        val page = ProviderViewModel(AiProvider.GEMINI, accounts, ai)
        page.test()
        waitUntil { page.work == null }
        assertTrue(page.notice!!.isError)
        assertTrue(requests.isEmpty())

        respond = { 200 to geminiAnswer("Hello.") }
        page.key = " not-a-real-key "
        page.model = "flash"
        page.test()
        waitUntil { page.work == null }
        assertEquals("It works. flash answered.", page.notice!!.text)
        assertNull(accounts.connection())

        page.save()
        waitUntil { page.work == null }
        assertEquals("", page.key)
        assertEquals(gemini, accounts.connection())

        // Another model for the same key, which nobody has to type again.
        val later = ProviderViewModel(AiProvider.GEMINI, accounts, ai)
        waitUntil { later.model == "flash" }
        assertEquals("", later.key)
        later.model = "pro"
        later.save()
        waitUntil { later.work == null }
        assertEquals(gemini.copy(model = "pro"), accounts.connection())
    }

    @Test fun `a mistyped Azure address is not saved with a key`() = runBlocking {
        val page = ProviderViewModel(AiProvider.AZURE, accounts, ai)
        page.key = "not-a-real-key"
        page.model = "mine"
        page.endpoint = "https://mine.openai.azure.com.example.com"
        page.save()
        waitUntil { page.work == null }
        assertTrue(page.notice!!.isError)
        assertNull(accounts.connection())
        assertTrue(requests.isEmpty())
    }

    @Test fun `signing in with ChatGPT opens the browser, and a refusal there comes back as a message`() = runBlocking {
        val opened = CopyOnWriteArrayList<String>()
        val login = login(opened)
        login.start()
        waitUntil { opened.isNotEmpty() }
        assertTrue(login.state.value is ChatGptLogin.State.Waiting)
        login.openAgain()
        assertEquals(2, opened.size)

        val page = opened.first().toHttpUrl()
        val back = page.queryParameter("redirect_uri") + "?error=access_denied&state=" + page.queryParameter("state")
        withContext(Dispatchers.IO) { URL(back).openConnection(java.net.Proxy.NO_PROXY).getInputStream().close() }
        waitUntil { login.state.value is ChatGptLogin.State.Idle }
        val state = login.state.value as ChatGptLogin.State.Idle
        assertTrue(state.isError)
        assertNotNull(state.message)
        assertNull(accounts.connection())
    }

    @Test fun `signing out keeps who it was, but nothing that still works`() = runBlocking {
        val opened = CopyOnWriteArrayList<String>()
        val session = ChatGptSession("ada@example.com", "client", "subject", "access", "refresh", "id", Long.MAX_VALUE)
        accounts.save(AiConnection(AiProvider.CHATGPT, session.encode(), "gpt"))
        val login = login(opened)
        assertEquals("ada@example.com", accounts.settings.first().current!!.label)
        login.signOut()
        waitUntil { login.state.value is ChatGptLogin.State.Idle }
        assertTrue("OpenAI could not be told", "could not" in (login.state.value as ChatGptLogin.State.Idle).message!!)
        assertNull(accounts.connection())
        assertEquals("ada@example.com", login.lastEmail)
        assertTrue(preferences.all.values.none { "refresh" == it || "\"refresh\"" in it.toString() })

        login.start()
        waitUntil { opened.size == 1 }
        assertEquals("client", opened[0].toHttpUrl().queryParameter("client_id"))
        login.start(asSomeoneElse = true)
        waitUntil { opened.size == 2 }
        assertTrue(opened[1].toHttpUrl().queryParameter("client_id") != "client")
        login.cancel()
    }

    @Test fun `the message about the ChatGPT plan is shown once`() {
        assertTrue(login().needsWelcome.value)
        login().welcomed()
        assertTrue(!login().needsWelcome.value)
        assertEquals("https://chatgpt.com/settings/usage", CHATGPT_USAGE)
    }

    private fun login(opened: MutableList<String> = mutableListOf()) =
        ChatGptLogin(accounts, ChatGptSignIn(http, "Tessera"), preferences, CoroutineScope(Dispatchers.Unconfined)) { opened += it }
}
