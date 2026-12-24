package dev.tessera.core.ai

import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okio.BufferedSource

/** OpenAI's older protocol, which OpenCode and Azure offer for every model. */
internal object ChatCompletions {
    fun body(model: String, system: String, user: String) = buildJsonObject {
        put("model", model)
        putJsonArray("messages") {
            message("system", system)
            message("user", user)
        }
    }

    fun read(company: String, answer: JsonElement?): String {
        val choice = answer.at("choices").items.firstOrNull()
        val message = choice.at("message")
        when (choice.at("finish_reason").string) {
            "length" -> throw cutOff()
            "content_filter" -> throw refused(company)
        }
        if (message.at("refusal").string != null) throw refused(company)
        return message.at("content").string.orBlame(company)
    }
}

/** What OpenAI uses now, for both API keys and ChatGPT plans. A plan only accepts the fields that are sent here. */
internal object Responses {
    fun body(model: String, system: String, user: String) = buildJsonObject {
        put("model", model)
        put("instructions", system)
        putJsonArray("input") { message("user", user) }
        put("store", false)
        put("stream", true)
    }

    /** Text only counts once `response.completed` has arrived. */
    fun read(connection: AiConnection, stream: BufferedSource): String {
        val company = connection.provider.company
        val text = StringBuilder()
        var refusal = false
        for (event in events(stream)) {
            when (event.at("type").string) {
                "response.output_text.delta" -> text.append(event.at("delta").string.orEmpty())
                "response.refusal.done" -> refusal = true
                "response.completed" -> return if (refusal) throw refused(company) else text.toString().orBlame(company)
                "response.failed" -> throw explain(connection, Rejection.read(0, event.at("response")))
                "response.incomplete" -> throw when (event.at("response").at("incomplete_details").at("reason").string) {
                    "content_filter" -> refused(company)
                    else -> cutOff()
                }
                "error" -> throw explain(connection, Rejection.read(event.at("status").string?.toIntOrNull() ?: 0, event))
            }
        }
        throw AiException("The connection to $company was lost before the answer was complete. Try again.")
    }

    /** Server-sent events: the `data` lines up to an empty line are one event. */
    private fun events(stream: BufferedSource): Sequence<JsonElement> = sequence {
        val data = StringBuilder()
        while (true) {
            val line = stream.readUtf8Line()
            if (line != null && line.startsWith("data:")) data.append(line, 5, line.length).append('\n')
            if (line.isNullOrEmpty()) {
                parseOrNull(data.toString())?.let { yield(it) }
                data.clear()
            }
            if (line == null) break
        }
    }
}

/** Anthropic's protocol, also for Claude on Azure. */
internal object Messages {
    const val FALLBACK_BETA = "server-side-fallback-2026-07-01"

    /** The models that can hand a request they decline to another model. Haiku and older ones cannot. */
    private val WITH_FALLBACK = listOf("claude-fable-5", "claude-opus-5", "claude-sonnet-5-5", "claude-sonnet-5-6")

    fun hasFallback(model: String) = WITH_FALLBACK.any(model::startsWith)

    fun body(model: String, system: String, user: String, fallback: Boolean) = buildJsonObject {
        put("model", model)
        put("max_tokens", 16_000)
        put("system", system)
        putJsonArray("messages") { message("user", user) }
        if (fallback) put("fallbacks", "default")
    }

    /** A refusal is a successful answer that may hold half a text, so the reason for stopping comes first. */
    fun read(company: String, answer: JsonElement?): String {
        when (answer.at("stop_reason").string) {
            "refusal" -> throw refused(company)
            "max_tokens", "model_context_window_exceeded" -> throw cutOff()
        }
        return answer.at("content").items
            .filter { it.at("type").string == "text" }
            .joinToString("") { it.at("text").string.orEmpty() }
            .orBlame(company)
    }
}

/** Gemini's `generateContent`. */
internal object GenerateContent {
    fun body(system: String, user: String) = buildJsonObject {
        putJsonObject("systemInstruction") { parts(system) }
        putJsonArray("contents") {
            addJsonObject {
                put("role", "user")
                parts(user)
            }
        }
    }

    fun read(company: String, answer: JsonElement?): String {
        if (answer.at("promptFeedback").at("blockReason").string != null) throw refused(company)
        val candidate = answer.at("candidates").items.firstOrNull()
        when (candidate.at("finishReason").string) {
            null, "STOP" -> Unit
            "MAX_TOKENS", "CONTINUATION" -> throw cutOff()
            "OTHER", "MALFORMED_RESPONSE" -> throw noAnswer(company)
            else -> throw refused(company)
        }
        return candidate.at("content").at("parts").items
            .filterNot { it.at("thought").string == "true" }
            .joinToString("") { it.at("text").string.orEmpty() }
            .orBlame(company)
    }

    private fun JsonObjectBuilder.parts(text: String) = putJsonArray("parts") { addJsonObject { put("text", text) } }
}

private fun JsonArrayBuilder.message(role: String, content: String) = addJsonObject {
    put("role", role)
    put("content", content)
}

private fun String?.orBlame(company: String): String = if (isNullOrBlank()) throw noAnswer(company) else this
