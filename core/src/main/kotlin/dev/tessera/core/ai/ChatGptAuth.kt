package dev.tessera.core.ai

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/** OpenAI's sign-in service, as much of it as an app on the user's own device needs. */
internal class ChatGptAuth(private val http: AiHttp) {
    class Configuration(val keys: HttpUrl, val revocation: HttpUrl)

    /** The addresses that OpenAI publishes instead of documenting. */
    suspend fun configuration(): Configuration {
        val answer = http.send(COMPANY, Request.Builder().url("$ISSUER/.well-known/openid-configuration").build(), TIMEOUT_SECONDS) {
            if (it.isSuccessful) it.json() else null
        }
        val keys = trusted(answer.at("jwks_uri").string)
        val revocation = trusted(answer.at("revocation_endpoint").string)
        if (answer.at("issuer").string != ISSUER || keys == null || revocation == null) throw unavailable()
        return Configuration(keys, revocation)
    }

    /** These addresses decide who is believed and who receives a refresh token, so no other owner is accepted. */
    private fun trusted(address: String?): HttpUrl? = address?.toHttpUrlOrNull()
        ?.takeIf { it.isHttps && (it.host == "openai.com" || it.host.endsWith(".openai.com")) }

    suspend fun signingKeys(address: HttpUrl): List<JsonElement> =
        http.send(COMPANY, Request.Builder().url(address).build(), TIMEOUT_SECONDS) { if (it.isSuccessful) it.json() else null }
            .at("keys").items

    suspend fun exchange(code: String, clientId: String, verifier: String, redirect: String): JsonElement? = token(
        "grant_type" to "authorization_code",
        "client_id" to clientId,
        "code" to code,
        "code_verifier" to verifier,
        "redirect_uri" to redirect,
    )

    suspend fun refresh(session: ChatGptSession): ChatGptSession {
        val token = session.refreshToken ?: throw signInAgain()
        val answer = token("grant_type" to "refresh_token", "client_id" to session.clientId, "refresh_token" to token)
        return session.copy(
            accessToken = answer.at("access_token").string ?: throw unavailable(),
            refreshToken = answer.at("refresh_token").string ?: token,
            expiresAt = expiry(answer),
        )
    }

    private suspend fun token(vararg fields: Pair<String, String>): JsonElement? {
        val request = Request.Builder().url("$ISSUER/api/accounts/oauth/token").post(form(*fields, "resource" to RESOURCE)).build()
        return http.send(COMPANY, request, TIMEOUT_SECONDS) { response ->
            val answer = response.json()
            if (response.isSuccessful) return@send answer
            throw if (Rejection.read(response.code, answer).codes.any(ENDED::contains)) signInAgain() else unavailable()
        }
    }

    /** True once OpenAI has confirmed it, which it also does for a token that had already ended. */
    suspend fun revoke(session: ChatGptSession, address: HttpUrl): Boolean {
        val fields = form("token" to session.refreshToken.orEmpty(), "token_type_hint" to "refresh_token", "client_id" to session.clientId)
        return http.send(COMPANY, Request.Builder().url(address).post(fields).build(), TIMEOUT_SECONDS) { it.isSuccessful }
    }

    private fun form(vararg fields: Pair<String, String>) =
        FormBody.Builder().apply { fields.forEach { (name, value) -> add(name, value) } }.build().once()

    companion object {
        const val COMPANY = "ChatGPT"
        const val ISSUER = "https://auth.openai.com"
        const val RESOURCE = "https://api.openai.com/v1"
        val AUTHORIZE = "$ISSUER/api/accounts/authorize".toHttpUrl()
        private const val TIMEOUT_SECONDS = 30L

        /** After these the only way on is a new sign-in. */
        private val ENDED = setOf(
            "invalid_grant", "invalid_refresh_token", "token_expired", "refresh_token_expired",
            "refresh_token_invalidated", "refresh_token_reused", "invalid_client",
        )

        fun expiry(answer: JsonElement?): Long =
            System.currentTimeMillis() + (answer.at("expires_in").string?.toLongOrNull() ?: 3600) * 1000

        fun signInAgain() = AiException("Your ChatGPT sign-in has ended. Sign in again.")
        fun unavailable() = AiException("The ChatGPT sign-in is not available right now. Try again in a few minutes.")
    }
}

/** Hands out access tokens that still work. */
internal class ChatGptAccess(private val auth: ChatGptAuth, private val save: suspend (String) -> Unit) {
    private val refreshing = Mutex()
    private var latest: ChatGptSession? = null
    private var isSaved = true

    suspend fun token(credential: String): String {
        val stored = ChatGptSession.decode(credential) ?: throw signInFirst()
        return refreshing.withLock {
            // A caller can still hold the session from before a refresh, and its refresh token works only once.
            var session = latest?.takeIf { it.clientId == stored.clientId && it.subject == stored.subject && it.expiresAt > stored.expiresAt } ?: stored
            if (session.accessToken == null) throw signInFirst()
            // Runs to the end even when the user cancels: a new refresh token that gets lost means signing in again.
            withContext(NonCancellable) {
                if (System.currentTimeMillis() > session.expiresAt - EARLY_MILLIS) {
                    session = auth.refresh(session)
                    latest = session
                    isSaved = false
                }
                if (!isSaved) store(session)
            }
            session.accessToken ?: throw signInFirst()
        }
    }

    private suspend fun store(session: ChatGptSession) {
        try {
            save(session.encode())
            isSaved = true
        } catch (_: Exception) {
            throw AiException("The ChatGPT sign-in could not be saved on this phone. Try again.")
        }
    }

    private fun signInFirst() = AiException("Sign in to ChatGPT first.")

    private companion object {
        const val EARLY_MILLIS = 5 * 60_000L
    }
}
