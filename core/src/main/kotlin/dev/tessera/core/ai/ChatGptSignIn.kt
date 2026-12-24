package dev.tessera.core.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlin.time.Duration.Companion.minutes

/**
 * "Sign in with ChatGPT" for apps that run on the user's own device. [returnLink] opens the app from the page that
 * the browser ends on, because Android does not let an app come to the front by itself.
 */
class ChatGptSignIn(client: OkHttpClient, private val appName: String, private val returnLink: String? = null) {
    sealed interface State {
        /** Open [url] in the system browser. It can hold a token, so it must not be logged or shown. */
        data class OpenBrowser(val url: String) : State {
            override fun toString() = "OpenBrowser"
        }
        data class Done(val session: ChatGptSession) : State
        data class Failed(val message: String) : State
    }

    private val auth = ChatGptAuth(AiHttp(client))

    /** What has to stay the same between opening the browser and using what it brings back. */
    private class Attempt(val hostId: String, val previous: ChatGptSession?, port: Int) {
        val redirect = "http://$LOOPBACK:$port$CALLBACK_PATH"
        val state = random()
        val nonce = random()
        val verifier = random()
    }

    /**
     * Listens on 127.0.0.1 for as long as the flow is collected. [previous] is a session that was signed out or expired.
     * [hostId] is a `urn:uuid:` that stays the same for this installation.
     */
    fun start(hostId: String, previous: ChatGptSession? = null): Flow<State> = flow {
        val server = try {
            ServerSocket(0, 10, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        } catch (_: IOException) {
            return@flow emit(State.Failed(CANNOT_LISTEN))
        }
        server.use {
            val attempt = Attempt(hostId, previous?.takeIf { it.clientId.isNotEmpty() }, server.localPort)
            emit(State.OpenBrowser(authorizationUrl(attempt).toString()))
            val result = try {
                val callback = withTimeoutOrNull(WAIT) { awaitCallback(server, attempt.state) }
                    ?: throw AiException("The sign-in was not finished in time. Try again.")
                State.Done(finish(attempt, callback))
            } catch (e: AiException) {
                State.Failed(e.message.orEmpty())
            }
            emit(result)
        }
    }.flowOn(Dispatchers.IO)

    /** Returns false when OpenAI could not be told, in which case the user can still disconnect in ChatGPT's settings. */
    suspend fun signOut(session: ChatGptSession): Boolean {
        if (session.refreshToken == null) return true
        for (wait in listOf(0L, 1_000L, 3_000L)) {
            delay(wait)
            try {
                if (auth.revoke(session, auth.configuration().revocation)) return true
            } catch (_: AiException) {
                // Worth another try: the token stays valid until OpenAI hears about it.
            }
        }
        return false
    }

    private fun authorizationUrl(attempt: Attempt): HttpUrl = ChatGptAuth.AUTHORIZE.newBuilder().apply {
        val previous = attempt.previous
        if (previous == null) {
            addQueryParameter("client_id", FIRST_CLIENT_ID)
            addQueryParameter("agent_name_hint", appName)
        } else {
            addQueryParameter("client_id", previous.clientId)
            previous.idToken?.let { addQueryParameter("id_token_hint", it) }
            previous.email?.let { addQueryParameter("login_hint", it) }
        }
        addQueryParameter("ext_agent_host_id", attempt.hostId)
        addQueryParameter("response_type", "code")
        addQueryParameter("redirect_uri", attempt.redirect)
        addQueryParameter("scope", "openid profile email offline_access resource.invoke $PLAN_SCOPE")
        addQueryParameter("resource", ChatGptAuth.RESOURCE)
        addQueryParameter("state", attempt.state)
        addQueryParameter("nonce", attempt.nonce)
        addQueryParameter("code_challenge_method", "S256")
        addQueryParameter("code_challenge", base64(MessageDigest.getInstance("SHA-256").digest(attempt.verifier.toByteArray())))
    }.build()

    private suspend fun finish(attempt: Attempt, callback: HttpUrl): ChatGptSession {
        val previous = attempt.previous
        when (callback.queryParameter("error")) {
            null -> Unit
            "access_denied" -> throw AiException("ChatGPT was not connected, because it was not allowed in the browser.")
            else -> throw AiException("ChatGPT could not finish the sign-in. Try again.")
        }
        val issued = callback.queryParameter("client_id")
        val clientId = if (previous == null) issued?.takeIf { it != FIRST_CLIENT_ID } else previous.clientId
        val code = callback.queryParameter("code")
        if (clientId.isNullOrEmpty() || code == null || (issued != null && issued != clientId)) {
            throw AiException("ChatGPT did not finish the sign-in. Try again.")
        }

        val keys = auth.signingKeys(auth.configuration().keys)
        val tokens = auth.exchange(code, clientId, attempt.verifier, attempt.redirect)
        val idToken = tokens.at("id_token").string ?: throw ChatGptAuth.unavailable()
        val account = IdToken.verify(idToken, keys, clientId, attempt.nonce)
        if (previous != null && previous.subject != account.subject) {
            throw AiException("This is not the ChatGPT account you used before. Choose \"Use a different account\" in settings.")
        }
        if (PLAN_SCOPE !in tokens.at("scope").string.orEmpty().split(' ')) {
            // Someone who signed in before is not asked again, so only a new registration can change the answer.
            val next = if (previous == null) "Sign in again" else "Choose \"Use a different account\" in settings"
            throw AiException("ChatGPT was not allowed to share your plan. $next and allow it.")
        }
        return ChatGptSession(
            email = account.email,
            clientId = clientId,
            subject = account.subject,
            accessToken = tokens.at("access_token").string ?: throw ChatGptAuth.unavailable(),
            refreshToken = tokens.at("refresh_token").string,
            idToken = idToken,
            expiresAt = ChatGptAuth.expiry(tokens),
        )
    }

    /** A blocked `accept` cannot be cancelled, so it returns every now and then to see whether anyone is still waiting. */
    private suspend fun awaitCallback(server: ServerSocket, state: String): HttpUrl {
        server.soTimeout = 300
        while (true) {
            currentCoroutineContext().ensureActive()
            val socket = try {
                server.accept()
            } catch (_: SocketTimeoutException) {
                continue
            } catch (_: IOException) {
                throw AiException(CANNOT_LISTEN)
            }
            socket.use { serve(it, state) }?.let { return it }
        }
    }

    /**
     * Answers one request. Null unless it is the browser coming back from this sign-in: any page or app
     * can reach this port, so a request without the right [state] must not end the wait either.
     */
    private fun serve(socket: Socket, state: String): HttpUrl? {
        val target = try {
            // Browsers open spare connections that never send anything. They must not hold up the real one.
            socket.soTimeout = 1_000
            requestTarget(socket.getInputStream().buffered())
        } catch (_: IOException) {
            return null
        }
        val url = target?.let { "http://$LOOPBACK$it".toHttpUrlOrNull() }?.takeIf { it.encodedPath == CALLBACK_PATH }
        val isOurs = url != null && url.queryParameter("state") == state
        try {
            val (status, text) = when {
                url == null -> "404 Not Found" to "There is nothing here."
                !isOurs -> "400 Bad Request" to "This sign-in is no longer active. Go back to $appName and start again."
                url.queryParameter("error") != null -> "200 OK" to "ChatGPT was not connected. Go back to $appName to try again."
                else -> "200 OK" to "You can go back to $appName now."
            }
            socket.getOutputStream().run {
                write(page(status, text, returnLink.takeIf { url != null }))
                flush()
            }
        } catch (_: IOException) {
            // The browser left without waiting for the page. What it brought still counts.
        }
        return url.takeIf { isOurs }
    }

    /** Reads the whole head, because closing a socket with unread data makes the browser show an error. */
    private fun requestTarget(input: InputStream): String? {
        val head = StringBuilder()
        val deadline = System.nanoTime() + 2_000_000_000
        while (head.length < MAX_HEAD && !head.endsWith("\r\n\r\n") && System.nanoTime() < deadline) {
            val byte = input.read()
            if (byte < 0) break
            head.append(byte.toChar())
        }
        val (method, target) = head.lineSequence().first().split(' ').takeIf { it.size == 3 } ?: return null
        return target.takeIf { method == "GET" }
    }

    /** The link is always exactly [link]. Nothing from the request goes into the page. */
    private fun page(status: String, text: String, link: String?): ByteArray {
        val button = if (link == null) "" else "<p><a href=\"${html(link)}\">${html("Back to $appName")}</a></p>"
        val body = """
            <!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width">
            <title>ChatGPT</title><body style="font: 18px sans-serif; margin: 20vh 24px; text-align: center">
            <p>${html(text)}</p>$button</body></html>
        """.trimIndent().toByteArray()
        val head = "HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n"
        return head.toByteArray() + body
    }

    private fun html(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")

    private companion object {
        /** Stands in for a client id until OpenAI has issued one. */
        const val FIRST_CLIENT_ID = "dynamic_agent_client"
        const val PLAN_SCOPE = "chatgpt.tokens.use.direct"
        const val LOOPBACK = "127.0.0.1"
        const val CALLBACK_PATH = "/auth/callback"
        const val MAX_HEAD = 64 * 1024
        const val CANNOT_LISTEN = "This phone did not let the app wait for the sign-in. Restart it and try again."
        val WAIT = 10.minutes

        fun random() = base64(ByteArray(32).also(SecureRandom()::nextBytes))
        fun base64(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
