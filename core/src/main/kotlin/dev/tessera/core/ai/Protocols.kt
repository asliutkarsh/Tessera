package dev.tessera.core.ai

import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okio.BufferedSource
import java.util.Base64

/** Gets the whole text so far, every time some more has arrived. */
internal typealias OnText = (String) -> Unit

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

/** The text of an answer while it comes in. */
private class Answer(private val onText: OnText) {
    private val text = StringBuilder()

    fun add(more: String?) {
        if (more.isNullOrEmpty()) return
        text.append(more)
        onText(text.toString())
    }

    fun finish(company: String): String = if (text.isBlank()) throw noAnswer(company) else text.toString()
}

private fun lost(company: String) = AiException("The connection to $company was lost before the answer was complete. Try again.")

/** OpenAI's older protocol, which OpenCode and Azure offer for every model. */
internal object ChatCompletions {
    fun body(model: String, system: String, user: Question) = buildJsonObject {
        put("model", model)
        putJsonArray("messages") {
            message("system", system)
            message(user) { picture ->
                addJsonObject {
                    put("type", "image_url")
                    putJsonObject("image_url") { put("url", picture.address) }
                }
                text("text", user.text)
            }
        }
        put("stream", true)
    }

    fun read(connection: AiConnection, stream: BufferedSource, onText: OnText): String {
        val company = connection.provider.company
        val answer = Answer(onText)
        for (event in events(stream)) {
            if (event.at("error") is JsonObject) throw explain(connection, Rejection.read(0, event))
            val choice = event.at("choices").items.firstOrNull()
            if (choice.at("delta").at("refusal").string != null) throw refused(company)
            answer.add(choice.at("delta").at("content").string)
            when (choice.at("finish_reason").string) {
                null -> Unit
                "length" -> throw cutOff()
                "content_filter" -> throw refused(company)
                else -> return answer.finish(company)
            }
        }
        throw lost(company)
    }
}

/** What OpenAI uses now, for both API keys and ChatGPT plans. A plan only accepts the fields that are sent here. */
internal object Responses {
    fun body(model: String, system: String, user: Question) = buildJsonObject {
        put("model", model)
        put("instructions", system)
        putJsonArray("input") {
            message(user) { picture ->
                addJsonObject {
                    put("type", "input_image")
                    put("image_url", picture.address)
                }
                text("input_text", user.text)
            }
        }
        put("store", false)
        put("stream", true)
    }

    /** Text only counts once `response.completed` has arrived. */
    fun read(connection: AiConnection, stream: BufferedSource, onText: OnText): String {
        val company = connection.provider.company
        val answer = Answer(onText)
        var refusal = false
        for (event in events(stream)) {
            when (event.at("type").string) {
                "response.output_text.delta" -> answer.add(event.at("delta").string)
                "response.refusal.done" -> refusal = true
                "response.completed" -> return if (refusal) throw refused(company) else answer.finish(company)
                "response.failed" -> throw explain(connection, Rejection.read(0, event.at("response")))
                "response.incomplete" -> throw when (event.at("response").at("incomplete_details").at("reason").string) {
                    "content_filter" -> refused(company)
                    else -> cutOff()
                }
                "error" -> throw explain(connection, Rejection.read(event.at("status").string?.toIntOrNull() ?: 0, event))
            }
        }
        throw lost(company)
    }
}

/** Anthropic's protocol, also for Claude on Azure. */
internal object Messages {
    const val FALLBACK_BETA = "server-side-fallback-2026-07-01"

    /** Thinking counts too. */
    private const val MAX_TOKENS = 48_000

    /** The models that can hand a request they decline to another model. Haiku and older ones cannot. */
    private val WITH_FALLBACK = listOf("claude-fable-5", "claude-opus-5", "claude-sonnet-5-5", "claude-sonnet-5-6")

    fun hasFallback(model: String) = WITH_FALLBACK.any(model::startsWith)

    fun body(model: String, system: String, user: Question, fallback: Boolean) = buildJsonObject {
        put("model", model)
        put("max_tokens", MAX_TOKENS)
        put("system", system)
        putJsonArray("messages") {
            message(user) { picture ->
                addJsonObject {
                    put("type", "image")
                    putJsonObject("source") {
                        put("type", "base64")
                        put("media_type", Jpeg.TYPE)
                        put("data", picture.base64)
                    }
                }
                text("text", user.text)
            }
        }
        if (fallback) put("fallbacks", "default")
        put("stream", true)
    }

    /** A refusal can come after half a text. When another model takes over, it goes on where the text stopped. */
    fun read(connection: AiConnection, stream: BufferedSource, onText: OnText): String {
        val company = connection.provider.company
        val answer = Answer(onText)
        for (event in events(stream)) {
            when (event.at("type").string) {
                "content_block_start" -> answer.add(event.at("content_block").at("text").string)
                "content_block_delta" -> answer.add(event.at("delta").at("text").string)
                "message_delta" -> when (event.at("delta").at("stop_reason").string) {
                    "refusal" -> throw refused(company)
                    "max_tokens", "model_context_window_exceeded" -> throw cutOff()
                }
                "message_stop" -> return answer.finish(company)
                "error" -> throw explain(connection, Rejection.read(0, event))
            }
        }
        throw lost(company)
    }
}

/** Gemini's `streamGenerateContent`. */
internal object GenerateContent {
    fun body(system: String, user: Question) = buildJsonObject {
        putJsonObject("systemInstruction") { putJsonArray("parts") { part(system) } }
        putJsonArray("contents") {
            addJsonObject {
                put("role", "user")
                putJsonArray("parts") {
                    user.picture?.let { picture ->
                        addJsonObject {
                            putJsonObject("inlineData") {
                                put("mimeType", Jpeg.TYPE)
                                put("data", picture.base64)
                            }
                        }
                    }
                    part(user.text)
                }
            }
        }
    }

    fun read(connection: AiConnection, stream: BufferedSource, onText: OnText): String {
        val company = connection.provider.company
        val answer = Answer(onText)
        for (event in events(stream)) {
            if (event.at("error") is JsonObject) throw explain(connection, Rejection.read(0, event))
            if (event.at("promptFeedback").at("blockReason").string != null) throw refused(company)
            val candidate = event.at("candidates").items.firstOrNull()
            candidate.at("content").at("parts").items
                .filterNot { it.at("thought").string == "true" }
                .forEach { answer.add(it.at("text").string) }
            when (candidate.at("finishReason").string) {
                null -> Unit
                "STOP" -> return answer.finish(company)
                "MAX_TOKENS", "CONTINUATION" -> throw cutOff()
                "OTHER", "MALFORMED_RESPONSE" -> throw noAnswer(company)
                else -> throw refused(company)
            }
        }
        throw lost(company)
    }

    private fun JsonArrayBuilder.part(text: String) = addJsonObject { put("text", text) }
}

/** What is asked, and a picture to look at with it. */
internal class Question(val text: String, val picture: Jpeg? = null)

internal class Jpeg(bytes: ByteArray) {
    val base64: String = Base64.getEncoder().encodeToString(bytes)
    val address get() = "data:$TYPE;base64,$base64"

    companion object {
        const val TYPE = "image/jpeg"
    }
}

private fun JsonArrayBuilder.message(role: String, content: String) = addJsonObject {
    put("role", role)
    put("content", content)
}

/** A plain text is what every model understands, so it only becomes a list of [parts] when there is a picture. That comes first. */
private fun JsonArrayBuilder.message(user: Question, parts: JsonArrayBuilder.(Jpeg) -> Unit) {
    if (user.picture == null) message("user", user.text)
    else addJsonObject {
        put("role", "user")
        putJsonArray("content") { parts(user.picture) }
    }
}

private fun JsonArrayBuilder.text(type: String, text: String) = addJsonObject {
    put("type", type)
    put("text", text)
}
