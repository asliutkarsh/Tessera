package dev.tessera.core.ai

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.Headers
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.util.UUID

/**
 * Talks to each provider in its own protocol. A refreshed ChatGPT session is handed to [saveCredential]
 * before it is used, because the old one stops working. Keep one instance, so that it is refreshed once.
 */
class AiClient(
    client: OkHttpClient = OkHttpClient(),
    saveCredential: suspend (AiProvider, String) -> Unit = { _, _ -> },
) {
    private val http = AiHttp(client)
    private val chatGpt = ChatGptAccess(ChatGptAuth(http)) { saveCredential(AiProvider.CHATGPT, it) }

    /** Throws [AiException]. Azure cannot list deployments with a key, so there this is empty. */
    suspend fun models(connection: AiConnection): List<AiModel> {
        val ready = connection.ready()
        val key = ready.credential
        return when (connection.provider) {
            AiProvider.OPENCODE_GO -> ModelLists.openCodeGo(get(ready, "https://opencode.ai/inference/go/v1/models", bearer(key)))
            AiProvider.OPENCODE -> ModelLists.openCode(get(ready, "https://opencode.ai/inference/v1/models", bearer(key)))
            AiProvider.GEMINI -> ModelLists.gemini(get(ready, "$GEMINI/models?pageSize=1000", headersOf("x-goog-api-key", key)))
            AiProvider.ANTHROPIC -> ModelLists.anthropic(get(ready, "$ANTHROPIC/models?limit=1000", anthropic(key, ANTHROPIC_VERSION)))
            AiProvider.AZURE -> emptyList<AiModel>().also { AzureAddress.parse(connection.endpoint) }
            AiProvider.CHATGPT -> ModelLists.chatGpt(get(ready, "$OPENAI/models", bearer(key)))
            AiProvider.OPENAI -> ModelLists.openAi(get(ready, "$OPENAI/models", bearer(key)))
        }
    }

    /** Whether the model can look at pictures, or null where the provider does not say. */
    suspend fun canLook(connection: AiConnection): Boolean? {
        if (connection.provider != AiProvider.OPENCODE && connection.provider != AiProvider.OPENCODE_GO) return null
        return try {
            models(connection).find { it.id == connection.model.trim() }?.canLook
        } catch (_: AiException) {
            null
        }
    }

    /**
     * One question, one answer. Throws [AiException]. Questions that belong together share a [conversation].
     * [picture] is a JPEG to look at. [onText] gets the answer as far as it has come, on a thread of the network.
     */
    suspend fun ask(
        connection: AiConnection,
        system: String,
        user: String,
        conversation: String = UUID.randomUUID().toString(),
        picture: ByteArray? = null,
        onText: (String) -> Unit = {},
    ): String {
        val model = connection.model.trim()
        if (model.isEmpty()) throw AiException("Choose a model in settings first.")
        val ready = connection.ready()
        val key = ready.credential
        val question = Question(user, picture?.let(::Jpeg))
        return when (connection.provider) {
            AiProvider.OPENCODE_GO, AiProvider.OPENCODE -> {
                val plan = if (connection.provider == AiProvider.OPENCODE_GO) "go/" else ""
                val url = "https://opencode.ai/inference/${plan}openai/v1/chat/completions".toHttpUrl()
                val headers = headersOf("Authorization", "Bearer $key", "x-opencode-session", conversation)
                post(ready, url, headers, ChatCompletions.body(model, system, question)) { ChatCompletions.read(ready, it.body.source(), onText) }
            }
            AiProvider.GEMINI -> {
                val url = "$GEMINI/models".toHttpUrl().newBuilder().addPathSegment("${model.removePrefix("models/")}:streamGenerateContent")
                    .addQueryParameter("alt", "sse").build()
                post(ready, url, headersOf("x-goog-api-key", key), GenerateContent.body(system, question)) { GenerateContent.read(ready, it.body.source(), onText) }
            }
            AiProvider.ANTHROPIC -> {
                val fallback = Messages.hasFallback(model)
                val headers = anthropic(key, ANTHROPIC_VERSION).newBuilder()
                    .apply { if (fallback) add("anthropic-beta", Messages.FALLBACK_BETA) }
                    .build()
                val body = Messages.body(model, system, question, fallback)
                post(ready, "$ANTHROPIC/messages".toHttpUrl(), headers, body) { Messages.read(ready, it.body.source(), onText) }
            }
            AiProvider.AZURE -> {
                val address = AzureAddress.parse(connection.endpoint)
                if (address.isClaude) {
                    val body = Messages.body(model, system, question, fallback = false)
                    post(ready, address.url, anthropic(key, AZURE_ANTHROPIC_VERSION), body) { Messages.read(ready, it.body.source(), onText) }
                } else {
                    val body = ChatCompletions.body(model, system, question)
                    post(ready, address.url, headersOf("api-key", key), body) { ChatCompletions.read(ready, it.body.source(), onText) }
                }
            }
            AiProvider.CHATGPT, AiProvider.OPENAI -> {
                val headers = bearer(key).newBuilder().add("Accept", "text/event-stream").build()
                post(ready, "$OPENAI/responses".toHttpUrl(), headers, Responses.body(model, system, question)) { Responses.read(ready, it.body.source(), onText) }
            }
        }
    }

    /** The same connection with a credential that can go into a header. */
    private suspend fun AiConnection.ready(): AiConnection {
        if (provider == AiProvider.CHATGPT) return copy(credential = chatGpt.token(credential))
        val key = credential.trim()
        if (key.isEmpty()) throw AiException("Add a key for ${provider.company} first.", keyPage(provider))
        // OkHttp would refuse such a header with a message that repeats the key.
        if (key.any { it !in '!'..'~' }) {
            throw AiException("A key has no spaces or line breaks in it. Copy it again.", keyPage(provider))
        }
        return copy(credential = key)
    }

    private suspend fun get(connection: AiConnection, url: String, headers: Headers): JsonElement? =
        send(connection, Request.Builder().url(url).headers(headers).build(), LIST_SECONDS) { it.json() }

    private suspend fun post(connection: AiConnection, url: HttpUrl, headers: Headers, body: JsonObject, read: (Response) -> String): String =
        send(connection, Request.Builder().url(url).headers(headers).post(body.toString().toByteArray().toRequestBody(JSON).once()).build(), null, read)

    private suspend fun <T> send(connection: AiConnection, request: Request, timeoutSeconds: Long?, read: (Response) -> T): T =
        http.send(connection.provider.company, request, timeoutSeconds) { response ->
            if (!response.isSuccessful) throw explain(connection, Rejection.read(response.code, response.json()))
            read(response)
        }

    private fun bearer(key: String) = headersOf("Authorization", "Bearer $key")
    private fun anthropic(key: String, version: String) = headersOf("x-api-key", key, "anthropic-version", version)

    companion object {
        private const val OPENAI = "https://api.openai.com/v1"
        private const val GEMINI = "https://generativelanguage.googleapis.com/v1beta"
        private const val ANTHROPIC = "https://api.anthropic.com/v1"
        private const val ANTHROPIC_VERSION = "2026-10-21"
        private const val AZURE_ANTHROPIC_VERSION = "2023-06-01"
        private const val LIST_SECONDS = 60L
        private val JSON = "application/json".toMediaType()

        /** What to suggest before the model list has been loaded. Null for Azure. */
        fun defaultModel(provider: AiProvider): String? = when (provider) {
            AiProvider.OPENCODE_GO, AiProvider.OPENCODE -> "glm-5.3"
            // Google moves this name along with its models.
            AiProvider.GEMINI -> "gemini-flash-latest"
            AiProvider.ANTHROPIC -> "claude-opus-5-6"
            AiProvider.AZURE -> null
            AiProvider.CHATGPT, AiProvider.OPENAI -> "gpt-6.2-sol"
        }

        /** Where a user gets a key, or null for ChatGPT. */
        fun keyPage(provider: AiProvider): String? = when (provider) {
            AiProvider.OPENCODE_GO, AiProvider.OPENCODE -> "https://opencode.ai/console"
            AiProvider.GEMINI -> "https://aistudio.google.com/apikey"
            AiProvider.ANTHROPIC -> "https://platform.claude.com/keys/api-keys"
            AiProvider.AZURE -> "https://ai.azure.com"
            AiProvider.CHATGPT -> null
            AiProvider.OPENAI -> "https://platform.openai.com/api-keys"
        }
    }
}

/** Where to send a request for whatever address a user copied from the Azure portal. */
internal class AzureAddress private constructor(val url: HttpUrl, val isClaude: Boolean) {
    companion object {
        private const val OPENAI = ".openai.azure.com"
        private const val FOUNDRY = ".services.ai.azure.com"

        /** The portal shows this one too, but these APIs are only documented for the other two names of the same resource. */
        private const val COGNITIVE = ".cognitiveservices.azure.com"
        private val HOSTS = listOf(OPENAI, FOUNDRY, COGNITIVE)

        /** Only the host is kept, and only when it is Azure's, so that a mistyped address cannot receive the key. */
        fun parse(endpoint: String): AzureAddress {
            val text = endpoint.trim()
            val pasted = (if ("://" in text) text else "https://$text").toHttpUrlOrNull()
            if (pasted == null || !pasted.isHttps || HOSTS.none(pasted.host::endsWith)) {
                throw AiException("Paste the address that the Azure portal shows for your resource. It looks like https://name.openai.azure.com.")
            }
            val isClaude = "anthropic" in pasted.pathSegments
            val path = if (isClaude) "anthropic/v1/messages" else "openai/v1/chat/completions"
            val host = if (pasted.host.endsWith(COGNITIVE)) pasted.host.removeSuffix(COGNITIVE) + (if (isClaude) FOUNDRY else OPENAI) else pasted.host
            return AzureAddress("https://$host/$path".toHttpUrl(), isClaude)
        }
    }
}
