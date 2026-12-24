package dev.tessera.app

import android.content.Context
import androidx.room.Room
import dev.tessera.app.data.AiAccounts
import dev.tessera.app.data.Sealer
import dev.tessera.app.data.TesseraDatabase
import dev.tessera.app.ui.CHATGPT_USAGE
import dev.tessera.app.ui.settings.ChatGptLogin
import dev.tessera.app.ui.settings.ProviderViewModel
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

/** The pages where an AI account is set up. Every answer is made up here, so nothing reaches the network. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AccountsTest {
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
    private val gemini = AiConnection(AiProvider.GEMINI, "not-a-real-key", "flash")

    @Before fun setMain() = Dispatchers.setMain(Dispatchers.Unconfined)

    @After fun close() {
        db.close()
        Dispatchers.resetMain()
    }

    private suspend fun waitUntil(condition: () -> Boolean) = withTimeout(30_000) { while (!condition()) delay(10) }

    private fun geminiAnswer(text: String) =
        """data: { "candidates": [{ "content": { "parts": [{ "text": ${kotlinx.serialization.json.JsonPrimitive(text)} }] }, "finishReason": "STOP" }] }""" + "\n\n"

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
