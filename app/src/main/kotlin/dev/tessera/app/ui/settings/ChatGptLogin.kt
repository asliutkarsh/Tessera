package dev.tessera.app.ui.settings

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import dev.tessera.app.data.AiAccounts
import dev.tessera.app.graph
import dev.tessera.app.ui.openPage
import dev.tessera.core.ai.AiClient
import dev.tessera.core.ai.AiConnection
import dev.tessera.core.ai.AiProvider
import dev.tessera.core.ai.ChatGptSession
import dev.tessera.core.ai.ChatGptSignIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * "Sign in with ChatGPT". The browser answers to a port on this phone while the app is out of sight, and Android may
 * destroy the activity in the meantime. So this lives as long as the process, not as long as a screen.
 */
class ChatGptLogin(
    private val accounts: AiAccounts,
    private val signIn: ChatGptSignIn,
    private val preferences: SharedPreferences,
    private val scope: CoroutineScope,
    private val openBrowser: (String) -> Unit,
) {
    sealed interface State {
        data class Idle(val message: String? = null, val isError: Boolean = false) : State
        /** [url] opens the sign-in again, for a user who lost the browser on the way. */
        data class Waiting(val url: String? = null) : State
        data object SigningOut : State
    }

    private val _state = MutableStateFlow<State>(State.Idle())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Who signed out here last. Signing in again as the same person uses the same registration at OpenAI. */
    val lastEmail: String? get() = remembered()?.email

    private val _needsWelcome = MutableStateFlow(!preferences.getBoolean(WELCOMED, false))
    val needsWelcome: StateFlow<Boolean> = _needsWelcome.asStateFlow()

    private var job: Job? = null

    fun start(asSomeoneElse: Boolean = false) {
        job?.cancel()
        _state.value = State.Waiting()
        job = scope.launch {
            val old = accounts.connection(AiProvider.CHATGPT)
            val oldSession = old?.let { ChatGptSession.decode(it.credential) }
            val previous = if (asSomeoneElse) null else oldSession ?: remembered()
            signIn.start(accounts.hostId(), previous).collect { step ->
                when (step) {
                    is ChatGptSignIn.State.OpenBrowser -> {
                        _state.value = State.Waiting(step.url)
                        openBrowser(step.url)
                    }
                    is ChatGptSignIn.State.Done -> {
                        val model = old?.model ?: AiClient.defaultModel(AiProvider.CHATGPT).orEmpty()
                        accounts.save(AiConnection(AiProvider.CHATGPT, step.session.encode(), model))
                        preferences.edit().remove(LAST_SESSION).apply()
                        _state.value = State.Idle()
                        // Nothing here can use the other account any more, so OpenAI should not let it in either.
                        if (asSomeoneElse && oldSession != null) signIn.signOut(oldSession)
                    }
                    is ChatGptSignIn.State.Failed -> _state.value = State.Idle(step.message, isError = true)
                }
            }
        }
    }

    fun openAgain() {
        (_state.value as? State.Waiting)?.url?.let(openBrowser)
    }

    fun cancel() {
        job?.cancel()
        _state.value = State.Idle()
    }

    fun signOut() {
        job?.cancel()
        _state.value = State.SigningOut
        job = scope.launch {
            val session = accounts.connection(AiProvider.CHATGPT)?.let { ChatGptSession.decode(it.credential) }
            val confirmed = session == null || signIn.signOut(session)
            if (session != null) preferences.edit().putString(LAST_SESSION, session.signedOut().encode()).apply()
            accounts.remove(AiProvider.CHATGPT)
            _state.value = State.Idle(
                if (confirmed) "Signed out." else "Signed out on this phone, but OpenAI could not be told. You can also disconnect Tessera in ChatGPT's settings.",
            )
        }
    }

    fun welcomed() {
        preferences.edit().putBoolean(WELCOMED, true).apply()
        _needsWelcome.value = false
    }

    private fun remembered(): ChatGptSession? = preferences.getString(LAST_SESSION, null)?.let(ChatGptSession::decode)

    companion object {
        private const val LAST_SESSION = "lastSession"
        private const val WELCOMED = "welcomed"

        private var shared: ChatGptLogin? = null

        fun of(app: Application): ChatGptLogin = shared ?: ChatGptLogin(
            accounts = app.graph.aiAccounts,
            signIn = ChatGptSignIn(app.graph.http, "Tessera", returnLink = "tessera://signed-in"),
            preferences = app.getSharedPreferences("chatgpt", Context.MODE_PRIVATE),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
            openBrowser = app::openPage,
        ).also { shared = it }
    }
}
